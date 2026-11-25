/**
 * Tier 2 · SHADOW 隔离（默认）：动态 import(entry) → 挂进 Shadow Root（已注入 SDK base.css）。
 * - 只有子路径变化时不重新挂载，只调用 onRoute(subpath)
 * - entry / 重试 / 宿主能力变化时卸载（调用 mount 返回的清理函数）后重新挂载
 * - mount 抛错或超时（默认 10 秒）显示错误卡片：插件 id、版本、错误信息、查看插件日志、重试
 */
import { useEffect, useRef, useState } from "react";
import { Spinner } from "@xkbot/ui";
import { resolvePageModule, type Cleanup, type PageModule } from "@xkbot/plugin-sdk";
import baseCss from "@xkbot/plugin-sdk/base.css?inline";
import { createPageContext, type HostServices } from "./services";
import { PluginErrorCard } from "./PluginErrorCard";
import s from "./tier2.module.css";

export const MOUNT_TIMEOUT_MS = 10_000;

export type ModuleLoader = (url: string) => Promise<unknown>;
const defaultLoader: ModuleLoader = (url) => import(/* @vite-ignore */ url);

let sharedSheet: CSSStyleSheet | null = null;
function injectBase(root: ShadowRoot) {
  try {
    if (!sharedSheet) { sharedSheet = new CSSStyleSheet(); sharedSheet.replaceSync(baseCss); }
    root.adoptedStyleSheets = [sharedSheet];
  } catch {
    // 不支持可构造样式表时退回 <style>（插件整体替换 innerHTML 会把它冲掉，属于降级）
    const st = document.createElement("style");
    st.textContent = baseCss;
    root.appendChild(st);
  }
}

/** 重试时给 URL 加参数：模块求值失败会被浏览器模块表缓存，同一 URL 再 import 仍得到同一个错误 */
export const retryUrl = (entry: string, attempt: number) => (attempt > 0 ? `${entry}${entry.includes("?") ? "&" : "?"}retry=${attempt}` : entry);

export interface ShadowHostProps {
  services: HostServices;
  entry: string;
  subpath: string;
  timeoutMs?: number;
  /** 测试注入；默认 import() */
  loader?: ModuleLoader;
  onViewLogs?: () => void;
}

type Phase = { phase: "loading" } | { phase: "ready" } | { phase: "error"; message: string };

export function ShadowHost({ services, entry, subpath, timeoutMs = MOUNT_TIMEOUT_MS, loader = defaultLoader, onViewLogs }: ShadowHostProps) {
  const wrap = useRef<HTMLDivElement>(null);
  const [state, setState] = useState<Phase>({ phase: "loading" });
  const [attempt, setAttempt] = useState(0);
  const subRef = useRef(subpath);
  subRef.current = subpath;
  const loaderRef = useRef(loader);
  loaderRef.current = loader;
  const modRef = useRef<PageModule | null>(null);
  const notified = useRef(subpath);

  useEffect(() => {
    const box = wrap.current;
    if (!box) return;
    let alive = true;
    let cleanup: Cleanup;
    const el = document.createElement("div");
    el.dataset.xkbotPlugin = services.pluginId;
    el.className = s.mount;
    box.appendChild(el);
    const shadow = el.attachShadow({ mode: "open" });
    injectBase(shadow);
    modRef.current = null;
    setState({ phase: "loading" });
    const ctx = createPageContext(services, () => subRef.current);

    const fail = (message: string) => {
      if (!alive) return;
      alive = false;
      clearTimeout(timer);
      el.remove();
      setState({ phase: "error", message });
    };
    const timer = setTimeout(() => fail(`入口模块在 ${Math.round(timeoutMs / 100) / 10} 秒内未完成挂载（超时）`), timeoutMs);

    (async () => {
      const mod = await loaderRef.current(retryUrl(entry, attempt));
      if (!alive) return;
      const page = resolvePageModule(mod);
      if (!page) throw new Error("入口模块没有导出页面定义：需要 export default definePage({ mount(root, ctx) { … } })");
      const r = await page.mount(shadow, ctx);
      if (!alive) { if (typeof r === "function") { try { r(); } catch { /* 已超时，忽略 */ } } return; }
      clearTimeout(timer);
      cleanup = r;
      modRef.current = page;
      notified.current = subRef.current;
      setState({ phase: "ready" });
    })().catch((e: unknown) => fail(e instanceof Error ? e.message : String(e)));

    return () => {
      alive = false;
      clearTimeout(timer);
      modRef.current = null;
      if (typeof cleanup === "function") {
        try { cleanup(); } catch (e) { console.error(`[plugin ${services.pluginId}] 卸载清理失败`, e); }
      }
      el.remove();
    };
  }, [entry, attempt, services, timeoutMs]);

  // 只有子路径变化：不重新挂载，调用 onRoute
  useEffect(() => {
    const page = modRef.current;
    if (state.phase !== "ready" || !page || notified.current === subpath) return;
    notified.current = subpath;
    try { page.onRoute?.(subpath); } catch (e) {
      console.error(`[plugin ${services.pluginId}] onRoute 失败`, e);
      services.toast("插件处理子路由失败", e instanceof Error ? e.message : String(e), "danger");
    }
  }, [subpath, state.phase, services]);

  return (
    <div className={s.frame}>
      {state.phase === "loading" && <div className={s.loading}><Spinner /><span>正在加载 <code>{entry}</code></span></div>}
      {state.phase === "error" && (
        <PluginErrorCard pluginId={services.pluginId} version={services.version} message={state.message}
          onRetry={() => setAttempt((a) => a + 1)} onViewLogs={onViewLogs} />
      )}
      <div ref={wrap} className={state.phase === "error" ? s.hidden : undefined} />
    </div>
  );
}
