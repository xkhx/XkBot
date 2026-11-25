/// <reference path="./env.d.ts" />
/**
 * @xkbot/plugin-sdk/mock —— 脱离 Bot 独立开发插件前端的 mock 宿主。
 *
 *   // web-src/dev.ts（只给 vite dev 用，不进库产物）
 *   import { createMockHost } from "@xkbot/plugin-sdk/mock";
 *   import page from "./src/editor";
 *   createMockHost(page, {
 *     plugin: { id: "wordbank", version: "dev" }, page: "editor",
 *     data: { entries: () => [...] },
 *     actions: { save: (body) => ({ ok: true, message: "已保存" }) },
 *   });
 *
 * 在普通页面里模拟控制台：设计令牌、主题 / 密度切换、Shadow Root（已注入 base.css）、
 * 子路径（存在 URL hash）、toast / confirm、事件推送（host.publish("updated")）。
 */
import type { ConfirmOptions, Density, PageContext, PageModule, ThemeMode, ToastKind } from "./index";
import type { ActionResult, WebRole } from "./schema";
import { assertName, normalizeTopic } from "./topics";
import baseCss from "./base.css?inline";
import tokensCss from "./mock-tokens.css?inline";

export type MockDataHandler = (query: Record<string, string>) => unknown | Promise<unknown>;
export type MockActionHandler = (body: unknown) => Partial<ActionResult> | void | Promise<Partial<ActionResult> | void>;

export interface MockHostOptions {
  /** 挂载位置（默认 document.body） */
  container?: HTMLElement;
  plugin?: { id: string; version: string };
  page?: string;
  user?: { username: string; role: WebRole };
  /** 数据源：名称 → 本地函数 */
  data?: Record<string, MockDataHandler>;
  /** 动作：名称 → 本地函数（返回 ok:false 时 ctx.api.action reject） */
  actions?: Record<string, MockActionHandler>;
  /** 模拟网络延迟（毫秒，默认 150） */
  latencyMs?: number;
  theme?: ThemeMode;
  density?: Density;
  /** 用 Shadow Root 挂载（默认 true，与控制台 SHADOW 模式一致） */
  shadow?: boolean;
}

export interface MockHost {
  ctx: PageContext;
  /** 模拟 Kotlin webUi.publish(topic, payload) */
  publish(topic: string, payload?: unknown): void;
  navigate(subpath: string): void;
  setTheme(mode: ThemeMode, density?: Density): void;
  remount(): Promise<void>;
  unmount(): void;
}

const HARNESS_CSS = `
.xk-mock { min-height: 100vh; background: var(--bg); color: var(--text-1); font-family: var(--font-sans); font-size: 14px; }
.xk-mock * { box-sizing: border-box; }
.xk-bar { position: sticky; top: 0; z-index: 5; display: flex; flex-wrap: wrap; gap: 8px; align-items: center; padding: 10px 16px; border-bottom: 1px solid var(--border); background: var(--surface-1); font-size: 12.5px; }
.xk-bar b { color: var(--plugin); font-family: var(--font-mono); }
.xk-bar input { font: 12px var(--font-mono); color: inherit; background: var(--bg-sunken); border: 1px solid var(--border-strong); border-radius: 6px; padding: 4px 8px; width: 220px; }
.xk-bar button { font: inherit; color: inherit; background: var(--surface-2); border: 1px solid var(--border-strong); border-radius: 6px; padding: 4px 10px; cursor: pointer; }
.xk-sp { flex: 1; }
.xk-stage { padding: 24px; max-width: 1560px; margin: 0 auto; }
.xk-toasts { position: fixed; right: 16px; bottom: 16px; display: flex; flex-direction: column; gap: 8px; z-index: 50; }
.xk-toast { min-width: 240px; max-width: 360px; padding: 10px 14px; border-radius: 10px; background: var(--surface-3); box-shadow: var(--shadow-pop); border-left: 3px solid var(--ok); font-size: 13px; }
.xk-toast.info { border-color: var(--info); } .xk-toast.warn { border-color: var(--warn); } .xk-toast.danger { border-color: var(--danger); }
.xk-toast small { display: block; color: var(--text-3); margin-top: 2px; }
.xk-dlg { border: 0; padding: 0; border-radius: 14px; background: var(--surface-2); color: var(--text-1); box-shadow: var(--shadow-pop); width: min(420px, 92vw); }
.xk-dlg::backdrop { background: var(--scrim); }
.xk-dlg form { padding: 20px; display: flex; flex-direction: column; gap: 12px; }
.xk-dlg h3 { margin: 0; font-size: 16px; } .xk-dlg p { margin: 0; color: var(--text-2); }
.xk-dlg input { font: 13px var(--font-mono); color: inherit; background: var(--bg-sunken); border: 1px solid var(--border-strong); border-radius: 6px; padding: 7px 10px; }
.xk-dlg menu { display: flex; justify-content: flex-end; gap: 8px; margin: 0; padding: 0; }
.xk-dlg button { font: inherit; color: inherit; background: var(--surface-3); border: 1px solid var(--border-strong); border-radius: 6px; padding: 6px 14px; cursor: pointer; }
.xk-dlg button.ok { background: var(--accent); color: var(--accent-fg); border-color: transparent; }
.xk-dlg button.ok.danger { background: var(--danger); color: #fff; }
.xk-dlg button:disabled { opacity: .5; cursor: not-allowed; }
`;

const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));
const clone = <T,>(v: T): T => (v === undefined ? v : (JSON.parse(JSON.stringify(v)) as T));

function el<K extends keyof HTMLElementTagNameMap>(tag: K, attrs: Record<string, string> = {}, text?: string): HTMLElementTagNameMap[K] {
  const n = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) n.setAttribute(k, v);
  if (text != null) n.textContent = text;
  return n;
}

function adoptCss(root: ShadowRoot | Document, css: string) {
  try {
    const sheet = new CSSStyleSheet();
    sheet.replaceSync(css);
    root.adoptedStyleSheets = [...root.adoptedStyleSheets, sheet];
  } catch {
    const s = document.createElement("style");
    s.textContent = css;
    (root instanceof Document ? root.head : root).appendChild(s);
  }
}

export function createMockHost(mod: PageModule, opts: MockHostOptions = {}): MockHost {
  const plugin = opts.plugin ?? { id: "dev-plugin", version: "dev" };
  const pageId = opts.page ?? "index";
  const user = opts.user ?? { username: "dev", role: "superadmin" as WebRole };
  const latency = opts.latencyMs ?? 150;
  const html = document.documentElement;
  html.dataset.theme = opts.theme ?? html.dataset.theme ?? "dark";
  html.dataset.density = opts.density ?? html.dataset.density ?? "comfortable";
  adoptCss(document, tokensCss + HARNESS_CSS);

  const container = opts.container ?? document.body;
  const shell = el("div", { class: "xk-mock" });
  const bar = el("div", { class: "xk-bar" });
  const stage = el("div", { class: "xk-stage" });
  const toasts = el("div", { class: "xk-toasts", role: "status" });
  shell.append(bar, stage, toasts);
  container.append(shell);

  const subpathFromHash = () => decodeURIComponent(location.hash.replace(/^#\/?/, ""));
  let subpath = subpathFromHash();
  const themeSubs = new Set<() => void>();
  const eventSubs = new Set<{ pattern: string; fn: (p: unknown) => void }>();

  // 工具栏：插件信息、子路径、主题、重新挂载
  bar.append(el("b", {}, `${plugin.id}@${plugin.version}`), el("span", {}, ` · /p/${plugin.id}/${pageId}/`));
  const subInput = el("input", { "aria-label": "子路径", placeholder: "子路径，如 entry/1" });
  subInput.value = subpath;
  subInput.addEventListener("change", () => host.navigate(subInput.value));
  const themeBtn = el("button", { type: "button" }, "切换主题");
  themeBtn.addEventListener("click", () => host.setTheme(html.dataset.theme === "dark" ? "light" : "dark"));
  const densityBtn = el("button", { type: "button" }, "切换密度");
  densityBtn.addEventListener("click", () => host.setTheme(html.dataset.theme as ThemeMode, html.dataset.density === "compact" ? "comfortable" : "compact"));
  const remountBtn = el("button", { type: "button" }, "重新挂载");
  remountBtn.addEventListener("click", () => void host.remount());
  bar.append(subInput, el("span", { class: "xk-sp" }), el("span", {}, `${user.username} · ${user.role}`), themeBtn, densityBtn, remountBtn);

  const toast = (title: string, desc?: string, kind: ToastKind = "ok") => {
    const t = el("div", { class: `xk-toast ${kind}` }, title);
    if (desc) t.append(el("small", {}, desc));
    toasts.append(t);
    setTimeout(() => t.remove(), kind === "danger" ? 6000 : 3600);
  };

  const confirmDlg = (o: ConfirmOptions) => new Promise<boolean>((resolve) => {
    const dlg = el("dialog", { class: "xk-dlg" });
    const form = el("form", { method: "dialog" });
    form.append(el("h3", {}, o.title));
    if (o.body) form.append(el("p", {}, o.body));
    const ok = el("button", { value: "ok", class: `ok${o.danger ? " danger" : ""}` }, o.okText ?? "确认");
    if (o.typeToConfirm) {
      const inp = el("input", { "aria-label": `输入 ${o.typeToConfirm} 以确认`, placeholder: `输入 ${o.typeToConfirm} 以确认` });
      ok.disabled = true;
      inp.addEventListener("input", () => { ok.disabled = inp.value.trim() !== o.typeToConfirm; });
      form.append(inp);
    }
    const menu = el("menu");
    menu.append(el("button", { value: "cancel", type: "submit" }, o.cancelText ?? "取消"), ok);
    form.append(menu);
    dlg.append(form);
    dlg.addEventListener("close", () => { resolve(dlg.returnValue === "ok"); dlg.remove(); });
    document.body.append(dlg);
    dlg.showModal();
  });

  const ctx: PageContext = {
    plugin: { ...plugin },
    page: { id: pageId },
    route: {
      get subpath() { return subpath; },
      navigate: (p) => host.navigate(p),
    },
    api: {
      async data<T>(source: string, query: Record<string, string> = {}) {
        assertName("数据源", source);
        await sleep(latency);
        const h = opts.data?.[source];
        if (!h) throw new Error(`数据源 ${plugin.id}/${source} 未注册（mock 返回 404）`);
        return clone(await h({ ...query })) as T;
      },
      async action<T>(name: string, body?: unknown) {
        assertName("动作", name);
        await sleep(latency);
        const h = opts.actions?.[name];
        if (!h) throw new Error(`动作 ${plugin.id}/${name} 未注册（mock 返回 404）`);
        const r = { ok: true, message: "", data: null, refresh: [], ...((await h(clone(body))) ?? {}) } as ActionResult;
        if (!r.ok) throw new Error(r.message || "操作失败");
        return clone(r) as T;
      },
      subscribe(topic, fn) {
        const sub = { pattern: normalizeTopic(plugin.id, topic), fn };
        eventSubs.add(sub);
        return () => { eventSubs.delete(sub); };
      },
    },
    ui: { toast, confirm: confirmDlg },
    nav: { open: (path) => toast("ctx.nav.open", `mock 宿主不跳转：${path}`, "info") },
    user: { ...user },
    theme: {
      get mode() { return (html.dataset.theme === "light" ? "light" : "dark") as ThemeMode; },
      get density() { return (html.dataset.density === "compact" ? "compact" : "comfortable") as Density; },
      onChange(fn) { themeSubs.add(fn); return () => { themeSubs.delete(fn); }; },
    },
  };

  let cleanup: void | (() => void);
  let mountEl: HTMLElement | null = null;

  async function mount() {
    mountEl = el("div", { "data-xkbot-plugin": plugin.id });
    stage.replaceChildren(mountEl);
    let root: ShadowRoot | HTMLElement = mountEl;
    if (opts.shadow !== false) {
      root = mountEl.attachShadow({ mode: "open" });
      adoptCss(root, baseCss);
    }
    try {
      cleanup = await mod.mount(root, ctx);
    } catch (e) {
      stage.replaceChildren(el("pre", { style: "color:var(--danger);white-space:pre-wrap" }, `mount 失败：${e instanceof Error ? e.stack ?? e.message : String(e)}`));
    }
  }

  const unmount = () => {
    try { if (typeof cleanup === "function") cleanup(); } catch (e) { console.error("[mock] 卸载清理失败", e); }
    cleanup = undefined;
    stage.replaceChildren();
  };

  const host: MockHost = {
    ctx,
    publish(topic, payload) {
      const full = normalizeTopic(plugin.id, topic);
      for (const s of eventSubs) {
        const match = s.pattern === full || (s.pattern.endsWith(".*") && full.startsWith(s.pattern.slice(0, -1)));
        if (match) s.fn(clone(payload));
      }
    },
    navigate(p) {
      const next = String(p ?? "").replace(/^\/+/, "");
      if (next === subpath) return;
      subpath = next;
      subInput.value = next;
      history.replaceState(null, "", next ? `#/${next}` : location.pathname + location.search);
      mod.onRoute?.(next);
    },
    setTheme(mode, density) {
      html.dataset.theme = mode;
      if (density) html.dataset.density = density;
      themeSubs.forEach((f) => f());
    },
    async remount() { unmount(); await mount(); },
    unmount,
  };

  window.addEventListener("hashchange", () => host.navigate(subpathFromHash()));
  void mount();
  return host;
}
