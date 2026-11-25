/**
 * 外壳的小型全局状态（不进 Query 缓存）：
 * - 命令面板开关（Topbar、Ctrl+K、设计规范页都能打开）
 * - 面包屑覆盖（插件页、插件配置页用插件名替换静态面包屑）
 * - 实时插件状态（plugin.state 事件：重载中时侧栏条目变灰转圈）
 * - 侧栏徽标覆盖（页面可主动推送计数 / 红点）
 */
import { useEffect, useSyncExternalStore } from "react";
import type { PluginState } from "@/api/types";
import type { NavIndicator } from "@/app/nav";

export interface NavBadge { count?: number | null; dot?: "warn" | "danger" | null }

/**
 * 侧栏「插件页面」的手动覆盖（手风琴）：
 * - openId：被手动点开的插件，此时其他插件一律收起；
 * - closedId：当前所在插件被手动收起；
 * 两者都没设时回到自动模式（只展开当前所在插件）。换页即清空。
 */
export interface NavAccordion { openId: string | null; closedId: string | null }

interface ShellState {
  paletteOpen: boolean;
  passwordOpen: boolean;
  crumbs: string[] | null;
  pluginStates: Record<string, PluginState>;
  badges: Partial<Record<NavIndicator, NavBadge>>;
  navAccordion: NavAccordion;
}

const navAuto: NavAccordion = { openId: null, closedId: null };

let state: ShellState = { paletteOpen: false, passwordOpen: false, crumbs: null, pluginStates: {}, badges: {}, navAccordion: navAuto };
const subs = new Set<() => void>();
const set = (patch: Partial<ShellState>) => { state = { ...state, ...patch }; subs.forEach((f) => f()); };

export function useShell<T>(sel: (s: ShellState) => T): T {
  return useSyncExternalStore((f) => { subs.add(f); return () => subs.delete(f); }, () => sel(state), () => sel(state));
}

export const shell = {
  get: () => state,
  openPalette: () => set({ paletteOpen: true }),
  closePalette: () => set({ paletteOpen: false }),
  togglePalette: () => set({ paletteOpen: !state.paletteOpen }),
  openPassword: () => set({ passwordOpen: true }),
  closePassword: () => set({ passwordOpen: false }),
  setCrumbs: (c: string[] | null) => set({ crumbs: c }),
  setPluginState: (id: string, s: PluginState) => set({ pluginStates: { ...state.pluginStates, [id]: s } }),
  /**
   * 侧栏插件分组的手风琴开关：
   * 收起「自己这组」只影响这一组（closedId）；展开某组时其他组全部收起（openId）。
   */
  toggleNavGroup: (id: string, curOpen: boolean) => {
    set({ navAccordion: curOpen ? { openId: null, closedId: id } : { openId: id, closedId: null } });
  },
  resetNavAccordion: () => {
    const a = state.navAccordion;
    if (a.openId || a.closedId) set({ navAccordion: navAuto });
  },
  setBadge: (k: NavIndicator, b: NavBadge | null) => {
    const badges = { ...state.badges };
    if (b) badges[k] = b; else delete badges[k];
    set({ badges });
  },
  reset: () => set({ paletteOpen: false, passwordOpen: false, crumbs: null, pluginStates: {}, badges: {}, navAccordion: navAuto }),
};

/** 页面用：覆盖面包屑（卸载时恢复为路由静态面包屑） */
export function useCrumbs(crumbs: string[] | null) {
  const key = crumbs ? crumbs.join("\u0000") : "";
  useEffect(() => {
    if (!key) return;
    shell.setCrumbs(key.split("\u0000"));
    return () => shell.setCrumbs(null);
  }, [key]);
}

/** 页面用：向侧栏推送徽标（覆盖默认计算值），卸载时撤销 */
export function useNavBadge(k: NavIndicator, b: NavBadge | null) {
  const key = b ? `${b.count ?? ""}|${b.dot ?? ""}` : "";
  useEffect(() => {
    if (!key) return;
    const [count, dot] = key.split("|");
    shell.setBadge(k, { count: count === "" ? null : Number(count), dot: (dot || null) as NavBadge["dot"] });
    return () => shell.setBadge(k, null);
  }, [k, key]);
}
