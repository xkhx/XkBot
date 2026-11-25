/**
 * 界面偏好：主题 / 密度 / 侧栏收起 / 固定到侧栏的自动页。持久化到 localStorage（键前缀 xk.）。
 * public/theme-init.js 在首屏前读取同样的键设置 <html data-theme data-density>，避免闪烁
 * （CSP 禁止内联脚本，所以它是独立文件）。
 */
import { useSyncExternalStore } from "react";
import type { Density, ThemeMode } from "@xkbot/tokens";

export interface Prefs {
  theme: ThemeMode;
  density: Density;
  /** null = 按窗口宽度自动（< 1280px 收起为图标轨道） */
  rail: boolean | null;
  /** 固定到侧栏「插件页面」分组的插件 id（只有自动页的插件） */
  pinned: string[];
}

const KEY = { theme: "xk.theme", density: "xk.density", rail: "xk.rail", pinned: "xk.pinned" } as const;

function read<T>(k: string, d: T): T {
  try { const v = localStorage.getItem(k); return v == null ? d : (JSON.parse(v) as T); } catch { return d; }
}
function write(k: string, v: unknown) {
  try { if (v == null) localStorage.removeItem(k); else localStorage.setItem(k, JSON.stringify(v)); } catch { /* 隐私模式 */ }
}

let prefs: Prefs = {
  theme: read<ThemeMode>(KEY.theme, "dark") === "light" ? "light" : "dark",
  density: read<Density>(KEY.density, "comfortable") === "compact" ? "compact" : "comfortable",
  rail: read<boolean | null>(KEY.rail, null),
  pinned: read<string[]>(KEY.pinned, []),
};
const subs = new Set<() => void>();

export function applyPrefsToDocument(p: Prefs = prefs) {
  const el = document.documentElement;
  el.dataset.theme = p.theme;
  el.dataset.density = p.density;
}

export function getPrefs(): Prefs { return prefs; }

export function setPrefs(patch: Partial<Prefs>) {
  prefs = { ...prefs, ...patch };
  for (const k of Object.keys(patch) as (keyof Prefs)[]) write(KEY[k], prefs[k]);
  applyPrefsToDocument();
  subs.forEach((f) => f());
}

export const toggleTheme = () => setPrefs({ theme: prefs.theme === "dark" ? "light" : "dark" });
export const toggleDensity = () => setPrefs({ density: prefs.density === "compact" ? "comfortable" : "compact" });
export const togglePinned = (id: string) => setPrefs({ pinned: prefs.pinned.includes(id) ? prefs.pinned.filter((x) => x !== id) : [...prefs.pinned, id] });

export function usePrefs(): Prefs {
  return useSyncExternalStore((f) => { subs.add(f); return () => subs.delete(f); }, () => prefs, () => prefs);
}

/** 主题变化订阅（插件 SDK 的 ctx.theme.onChange 用） */
export function onPrefsChange(fn: () => void) { subs.add(fn); return () => { subs.delete(fn); }; }
