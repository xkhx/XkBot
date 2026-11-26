/**
 * 类型化 fetch 封装。约定：
 * - `credentials: "same-origin"`：会话在 HttpOnly Cookie 里，前端不读写 token（不进 localStorage）
 * - 401 → 调用 onUnauthorized（应用里清缓存并跳 /login?next=当前路径）；`skipAuthRedirect` 可关闭（登录、/me 探测）
 * - 403 → 通知「权限不足」（去重）；仍然抛 ApiError，调用方可以忽略
 * - 429 → 抛 ApiError kind=rate_limited，message 为后端文案
 * - HTTP 200 + `{ ok: false, message }` → 抛 ApiError kind=business（后端大量写接口这样表示业务失败）
 * - 其余非 2xx → kind=http；网络失败 → kind=network
 */
import { toast } from "@xkbot/ui";

export type ApiErrorKind = "unauthorized" | "forbidden" | "not_found" | "rate_limited" | "business" | "http" | "network";

export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly status: number;
  readonly body: unknown;
  /** 已由客户端弹过通知（全局 MutationCache 据此不再重复弹） */
  notified = false;
  constructor(kind: ApiErrorKind, status: number, message: string, body?: unknown) {
    super(message);
    this.name = "ApiError";
    this.kind = kind;
    this.status = status;
    this.body = body;
  }
}

export const isApiError = (e: unknown): e is ApiError => e instanceof ApiError;

export interface RequestOptions {
  method?: "GET" | "POST" | "DELETE" | "PUT" | "PATCH";
  body?: unknown;
  query?: Record<string, string | number | boolean | null | undefined>;
  signal?: AbortSignal;
  /** 401 时不跳登录（登录接口、会话探测） */
  skipAuthRedirect?: boolean;
  /** 403 时不弹「权限不足」 */
  silentForbidden?: boolean;
  /** 不把 `{ok:false}` 当成错误（极少用：需要自己读 message 的场景） */
  allowBusinessFailure?: boolean;
}

interface ApiConfig {
  onUnauthorized: () => void;
}
const config: ApiConfig = { onUnauthorized: () => {} };
/** 由应用启动时注入（见 main.tsx 的 configureApi 调用） */
export function configureApi(c: Partial<ApiConfig>) { Object.assign(config, c); }

export function buildUrl(path: string, query?: RequestOptions["query"]): string {
  if (!query) return path;
  const qs = new URLSearchParams();
  for (const [k, v] of Object.entries(query)) if (v !== undefined && v !== null && v !== "") qs.set(k, String(v));
  const s = qs.toString();
  return s ? `${path}${path.includes("?") ? "&" : "?"}${s}` : path;
}

function messageOf(body: unknown, fallback: string): string {
  if (body && typeof body === "object") {
    const b = body as Record<string, unknown>;
    if (typeof b.message === "string" && b.message) return b.message;
    if (typeof b.error === "string" && b.error) return b.error;
  }
  if (typeof body === "string" && body.trim() && body.length < 300) return body.trim();
  return fallback;
}

export async function request<T>(path: string, opts: RequestOptions = {}): Promise<T> {
  const { method = opts.body !== undefined ? "POST" : "GET", body, query, signal } = opts;
  const headers: Record<string, string> = { Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";

  let res: Response;
  try {
    res = await fetch(buildUrl(path, query), {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      credentials: "same-origin",
      signal,
    });
  } catch (e) {
    if ((e as Error)?.name === "AbortError") throw e;
    throw new ApiError("network", 0, "无法连接到控制台后端，请检查网络或服务是否运行");
  }

  const text = await res.text();
  let data: unknown = undefined;
  if (text) {
    try { data = JSON.parse(text); } catch { data = text; }
  }

  if (res.status === 401) {
    const err = new ApiError("unauthorized", 401, "登录已失效，请重新登录", data);
    if (!opts.skipAuthRedirect) config.onUnauthorized();
    throw err;
  }
  if (res.status === 403) {
    const err = new ApiError("forbidden", 403, messageOf(data, "权限不足"), data);
    if (!opts.silentForbidden) {
      toast("权限不足", { desc: err.message !== "权限不足" && err.message !== "Forbidden" ? err.message : "当前账号没有执行该操作的权限", kind: "danger", dedupeKey: "api-403" });
      err.notified = true;
    }
    throw err;
  }
  if (res.status === 429) throw new ApiError("rate_limited", 429, messageOf(data, "请求过于频繁，请稍后重试"), data);
  if (res.status === 404) throw new ApiError("not_found", 404, messageOf(data, "资源不存在"), data);
  if (!res.ok) throw new ApiError("http", res.status, messageOf(data, `请求失败（HTTP ${res.status}）`), data);

  if (!opts.allowBusinessFailure && data && typeof data === "object" && !Array.isArray(data) && (data as { ok?: unknown }).ok === false) {
    throw new ApiError("business", res.status, messageOf(data, "操作失败"), data);
  }
  return data as T;
}

export const http = {
  get: <T>(path: string, query?: RequestOptions["query"], o?: Omit<RequestOptions, "method" | "query" | "body">) => request<T>(path, { ...o, method: "GET", query }),
  post: <T>(path: string, body?: unknown, o?: Omit<RequestOptions, "method" | "body">) => request<T>(path, { ...o, method: "POST", body: body ?? {} }),
  del: <T>(path: string, o?: Omit<RequestOptions, "method">) => request<T>(path, { ...o, method: "DELETE" }),
};

/** 把错误转成给人看的一句话 */
export function errorMessage(e: unknown): string {
  if (isApiError(e)) return e.message;
  if (e instanceof Error) return e.message;
  return String(e);
}
