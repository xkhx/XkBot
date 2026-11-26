/**
 * Tier 2 宿主能力（DESIGN §3.9 PageContext）。SHADOW 模式直接把它包成 ctx 交给插件；
 * IFRAME 模式由 IframeHost 收到 postMessage 后调用 dispatchFrameOp 代发。
 * 经由 ctx 发出的请求限定在本插件的 /api/plugins/{id}/ui/** 与事件命名空间 plugin.{id}.*。
 *
 * 注意：这只约束 ctx.api，**不是**安全边界。SHADOW 模式下插件脚本与控制台同源，
 * 可以直接 fetch 任意 /api 并以当前登录者身份执行；不完全可信的插件请用 IFRAME，
 * 或全局设置 plugin-isolation = "iframe"。
 */
import { confirm as uiConfirm, toast as uiToast } from "@xkbot/ui";
import { assertName, normalizeTopic, type ConfirmOptions, type Density, type PageContext, type ThemeMode, type ToastKind } from "@xkbot/plugin-sdk";
import { api } from "@/api/endpoints";
import type { Role } from "@/api/types";
import { getPrefs, onPrefsChange } from "@/app/prefs";
import { eventStream } from "@/realtime/events";
import { normalizeSubpath, validateNavPath } from "../nav";

export interface HostServices {
  pluginId: string;
  version: string;
  pageId: string;
  user: { username: string; role: Role };
  data(source: string, query?: Record<string, string>): Promise<unknown>;
  action(name: string, body?: unknown): Promise<unknown>;
  subscribe(topic: string, fn: (payload: unknown) => void): () => void;
  toast(title: string, desc?: string, kind?: ToastKind): void;
  confirm(opts: ConfirmOptions): Promise<boolean>;
  /** 本页子路径跳转 */
  navigate(subpath: string, replace?: boolean): void;
  /** 站内其他页面（宿主校验） */
  open(path: string): void;
  theme(): { mode: ThemeMode; density: Density };
  onTheme(fn: () => void): () => void;
}

export interface HostServiceDeps {
  pluginId: string;
  version: string;
  pageId: string;
  user: { username: string; role: Role };
  /** 路由跳转（href 已校验） */
  go: (href: string, replace?: boolean) => void;
}

const KINDS: ToastKind[] = ["ok", "info", "warn", "danger"];
const str = (v: unknown, max: number) => String(v ?? "").slice(0, max);

function cleanQuery(q: unknown): Record<string, string> {
  const out: Record<string, string> = {};
  if (q && typeof q === "object") for (const [k, v] of Object.entries(q as Record<string, unknown>)) if (v != null) out[k] = String(v);
  return out;
}

export function createHostServices(d: HostServiceDeps): HostServices {
  return {
    pluginId: d.pluginId, version: d.version, pageId: d.pageId, user: d.user,
    data: (source, query) => api.ui.data(d.pluginId, assertName("数据源", source), cleanQuery(query)),
    action: (name, body) => api.ui.action(d.pluginId, assertName("动作", name), body ?? {}),
    subscribe(topic, fn) {
      const full = normalizeTopic(d.pluginId, topic);
      return eventStream.on(full, (payload) => fn(payload));
    },
    toast: (title, desc, kind) => { uiToast(str(title, 200), desc ? str(desc, 500) : undefined, KINDS.includes(kind as ToastKind) ? kind : "info"); },
    confirm: (o) => uiConfirm({
      title: str(o?.title, 120) || "确认",
      body: o?.body ? str(o.body, 1000) : undefined,
      okText: o?.okText ? str(o.okText, 24) : undefined,
      cancelText: o?.cancelText ? str(o.cancelText, 24) : undefined,
      danger: !!o?.danger,
      typeToConfirm: o?.typeToConfirm ? str(o.typeToConfirm, 120) : undefined,
      audit: false,
    }),
    navigate(subpath, replace) {
      const sub = normalizeSubpath(subpath);
      if (sub == null) { uiToast("已拦截无效的子路径", str(subpath, 200), "warn"); return; }
      d.go(`/p/${encodeURIComponent(d.pluginId)}/${encodeURIComponent(d.pageId)}${sub ? `/${sub}` : ""}`, replace);
    },
    open(path) {
      const href = validateNavPath(path);
      if (!href) { uiToast("已拦截插件发起的跳转", `只允许站内页面：${str(path, 200)}`, "warn"); return; }
      d.go(href);
    },
    theme: () => { const p = getPrefs(); return { mode: p.theme, density: p.density }; },
    onTheme(fn) {
      let last = `${getPrefs().theme}|${getPrefs().density}`;
      return onPrefsChange(() => { const k = `${getPrefs().theme}|${getPrefs().density}`; if (k !== last) { last = k; fn(); } });
    },
  };
}

/** SHADOW 模式的 ctx（subpath 由宿主实时更新） */
export function createPageContext(svc: HostServices, getSubpath: () => string): PageContext {
  return {
    plugin: { id: svc.pluginId, version: svc.version },
    page: { id: svc.pageId },
    route: {
      get subpath() { return getSubpath(); },
      navigate: (sub, opts) => svc.navigate(sub, opts?.replace),
    },
    api: {
      data: <T,>(source: string, query?: Record<string, string>) => svc.data(source, query) as Promise<T>,
      action: <T,>(name: string, body?: unknown) => svc.action(name, body) as Promise<T>,
      subscribe: (topic, fn) => svc.subscribe(topic, fn),
    },
    ui: { toast: (t, desc, kind) => svc.toast(t, desc, kind), confirm: (o) => svc.confirm(o) },
    nav: { open: (p) => svc.open(p) },
    user: { username: svc.user.username, role: svc.user.role },
    theme: {
      get mode() { return svc.theme().mode; },
      get density() { return svc.theme().density; },
      onChange: (fn) => svc.onTheme(fn),
    },
  };
}

/**
 * IFRAME 桥：执行 iframe 发来的一次请求。返回值必须可结构化克隆。
 * subscribe / unsubscribe 由 IframeHost 自己管理（需要回推事件）。
 */
export async function dispatchFrameOp(svc: HostServices, op: string, args: unknown[]): Promise<unknown> {
  const a = Array.isArray(args) ? args : [];
  switch (op) {
    case "data": return svc.data(String(a[0] ?? ""), cleanQuery(a[1]));
    case "action": return svc.action(String(a[0] ?? ""), a[1]);
    case "toast": svc.toast(str(a[0], 200), a[1] == null ? undefined : str(a[1], 500), a[2] as ToastKind); return null;
    case "confirm": return svc.confirm((a[0] ?? {}) as ConfirmOptions);
    case "navigate": svc.navigate(String(a[0] ?? ""), !!(a[1] as { replace?: boolean } | undefined)?.replace); return null;
    case "open": svc.open(String(a[0] ?? "")); return null;
    default: throw new Error(`不支持的操作：${str(op, 40)}`);
  }
}
