/**
 * 登录后的外壳：侧栏 + 顶栏 + 内容 + 状态栏，以及命令面板、修改密码对话框、事件流与全局快捷键。
 * 页面组件渲染在 <Outlet/> 处，外层已有 .page 容器（最大宽 1560、内边距），页面只需输出 PageHeader + 内容。
 */
import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from "react";
import { Outlet, useRouterState } from "@tanstack/react-router";
import { usePrefs, setPrefs } from "@/app/prefs";
import { eventStream, useEvent } from "@/realtime/events";
import { useEventInvalidation } from "@/realtime/invalidation";
import { api } from "@/api/endpoints";
import { handleUnauthorized } from "@/auth/session";
import { ChangePasswordDialog } from "./ChangePasswordDialog";
import { Palette } from "./Palette";
import { RouteGate } from "./RouteStates";
import { shell } from "./shellStore";
import { Sidebar } from "./Sidebar";
import { StatusBar } from "./StatusBar";
import { Topbar, useCurrentCrumbs } from "./Topbar";
import s from "./Shell.module.css";

function useMedia(query: string): boolean {
  return useSyncExternalStore(
    (f) => { const m = matchMedia(query); m.addEventListener("change", f); return () => m.removeEventListener("change", f); },
    () => matchMedia(query).matches,
    () => false,
  );
}

const NAV_ID = "app-sidebar";

/** 页面容器的 key：插件页的子路由（/p/:plugin/:page/*）属于同一页面，不应触发重挂载 */
function pageKey(pathname: string): string {
  const m = /^\/p\/[^/]+\/[^/]+/.exec(pathname);
  return m ? m[0] : pathname;
}

export function AppShell() {
  const prefs = usePrefs();
  const mobile = useMedia("(max-width: 860px)");
  const narrow = useMedia("(max-width: 1279px)");
  const rail = !mobile && (prefs.rail ?? narrow);
  const [navOpen, setNavOpen] = useState(false);
  const mainRef = useRef<HTMLElement>(null);
  const location = useRouterState({ select: (st) => st.location });
  const crumbs = useCurrentCrumbs();

  const toggleRail = useCallback(() => setPrefs({ rail: !rail }), [rail]);

  // 事件流：登录后连接，离开外壳（登出）断开
  useEffect(() => {
    eventStream.start();
    // 1008：先探测会话。已失效 → 走 401 流程跳登录；会话还在（多半是 Origin 不匹配）→ 停在断开状态，由状态栏手动重试
    const off = eventStream.onPolicyClose(() => {
      void api.auth.me().catch((e: unknown) => {
        if ((e as { status?: number } | null)?.status === 401) handleUnauthorized();
      });
    });
    return () => { off(); eventStream.stop(); shell.reset(); };
  }, []);
  useEventInvalidation();
  useEvent("plugin.state", (d) => shell.setPluginState(d.id, d.state));

  // 路由切换：关闭抽屉导航、回到顶部、更新标题；侧栏插件分组回到「只展开当前插件」
  useEffect(() => {
    setNavOpen(false);
    shell.resetNavAccordion();
    mainRef.current?.scrollTo({ top: 0 });
  }, [location.pathname]);
  useEffect(() => { document.title = `${crumbs[crumbs.length - 1]} · XkBot 控制台`; }, [crumbs]);

  // 全局快捷键：Ctrl/⌘+K 命令面板；[ 收起侧栏；Esc 关闭抽屉导航
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = (e.composedPath?.()[0] ?? e.target) as HTMLElement | null;
      const typing = !!t && (t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName));
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === "k") { e.preventDefault(); shell.togglePalette(); return; }
      if (e.key === "Escape" && navOpen) { setNavOpen(false); return; }
      if (typing || e.ctrlKey || e.metaKey || e.altKey) return;
      if (e.key === "[" && !shell.get().paletteOpen) { e.preventDefault(); toggleRail(); }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [navOpen, toggleRail]);

  return (
    <div className={s.app} data-rail={rail} data-nav-open={mobile && navOpen}>
      <a href="#main" className={s.skip}>跳到主要内容</a>
      <Sidebar id={NAV_ID} rail={rail} onToggleRail={toggleRail} />
      <div className={s.scrim} onClick={() => setNavOpen(false)} aria-hidden />
      <Topbar onOpenNav={() => setNavOpen(true)} navOpen={navOpen} navId={NAV_ID} />
      <main className={s.main} id="main" ref={mainRef} tabIndex={-1}>
        <div className={s.page} key={pageKey(location.pathname)}>
          <RouteGate>
            <Outlet />
          </RouteGate>
        </div>
      </main>
      <StatusBar />
      <Palette onToggleRail={toggleRail} />
      <ChangePasswordDialog />
    </div>
  );
}
