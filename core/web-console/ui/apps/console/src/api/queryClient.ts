import { MutationCache, QueryCache, QueryClient, type QueryKey } from "@tanstack/react-query";
import { toast } from "@xkbot/ui";
import { ApiError, errorMessage, isApiError } from "./client";

/**
 * Mutation 约定（mutationOptions 的 meta）：
 * - `invalidates`: 成功后失效的 query key 前缀列表，例如 `[qk.plugins.all, qk.overview.all]`
 * - `success`: 成功通知标题；为函数时以返回数据生成；为 false 不弹
 * - `errorTitle`: 失败通知标题（默认「操作失败」）；`silentError: true` 不弹
 * 失败通知统一在这里弹，页面不必各自 try/catch。
 */
export interface MutationMeta extends Record<string, unknown> {
  invalidates?: QueryKey[];
  success?: string | false | ((data: unknown, variables: unknown) => string | { title: string; desc?: string } | false);
  errorTitle?: string;
  silentError?: boolean;
}

declare module "@tanstack/react-query" {
  interface Register {
    defaultError: Error;
    mutationMeta: MutationMeta;
  }
}

function retry(count: number, err: Error): boolean {
  if (isApiError(err) && ["unauthorized", "forbidden", "not_found", "business", "rate_limited"].includes(err.kind)) return false;
  return count < 2;
}

export function createQueryClient(): QueryClient {
  const client: QueryClient = new QueryClient({
    defaultOptions: {
      queries: { staleTime: 10_000, retry, refetchOnWindowFocus: true },
      mutations: { retry: false },
    },
    queryCache: new QueryCache({
      onError: (err, query) => {
        // 只有已有数据的后台刷新失败才提示；首次加载失败由页面自己展示错误状态
        if (query.state.data !== undefined && isApiError(err) && err.kind === "network") {
          toast("连接中断", { desc: "后台刷新失败，正在重试", kind: "warn", dedupeKey: "net" });
        }
      },
    }),
    mutationCache: new MutationCache({
      onSuccess: (data, variables, _ctx, mutation) => {
        const meta = mutation.meta;
        for (const key of meta?.invalidates ?? []) void client.invalidateQueries({ queryKey: key });
        const s = meta?.success;
        if (!s) return;
        const r = typeof s === "function" ? s(data, variables) : s;
        if (!r) return;
        const msg = (data as { message?: string } | undefined)?.message;
        if (typeof r === "string") toast(r, msg || undefined, "ok");
        else toast(r.title, r.desc, "ok");
      },
      onError: (err, _v, _c, mutation) => {
        if (mutation.meta?.silentError) return;
        if (err instanceof ApiError && (err.notified || err.kind === "unauthorized")) return;
        toast(mutation.meta?.errorTitle ?? "操作失败", errorMessage(err), "danger");
      },
    }),
  });
  return client;
}
