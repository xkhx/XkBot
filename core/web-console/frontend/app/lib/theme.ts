/**
 * 主题切换：light / dark / system 三态。
 *
 * 实现要点：
 * - `system`：默认值；跟随 `prefers-color-scheme: dark` 媒体查询
 * - 用户显式选 light / dark 时持久化到 localStorage，跨刷新保留
 * - 选 system 时清掉 localStorage，回归"跟随系统"
 * - DOM 副作用统一在 [applyTheme] 里：给 `<html>` 加 / 删 `dark` class
 *
 * 防首屏 flash：本文件还导出 [THEME_INIT_SCRIPT]，以 `<script>` 形式同步注入到
 * `<head>` 顶部，确保首次渲染前 `dark` class 就位。
 */
import { useCallback, useEffect, useState } from "react"

export type Theme = "light" | "dark" | "system"
export type ResolvedTheme = "light" | "dark"

const STORAGE_KEY = "xkbot.console.theme"

/**
 * 同步注入到 `<head>` 的初始化脚本：在 React 接管前先设好 `<html class="dark">`，
 * 避免主题切换时 light → dark 的瞬间闪烁。
 *
 * 该脚本读取 localStorage 与 prefers-color-scheme，与 [resolveTheme] 行为一致。
 */
export const THEME_INIT_SCRIPT = `
(function() {
  try {
    var stored = localStorage.getItem('${STORAGE_KEY}');
    var dark = stored === 'dark' ||
      ((!stored || stored === 'system') &&
        window.matchMedia('(prefers-color-scheme: dark)').matches);
    if (dark) document.documentElement.classList.add('dark');
    else document.documentElement.classList.remove('dark');
  } catch (e) {
    /* SSR / 隐私模式下 localStorage 抛 SecurityError，静默 fallback 到默认（dark） */
    document.documentElement.classList.add('dark');
  }
})();
`.trim()

/** 把 theme 偏好解析为最终 light/dark；用于显示"当前实际是哪个". */
function resolveTheme(theme: Theme): ResolvedTheme {
  if (theme === "system") {
    if (typeof window === "undefined") return "dark"
    return window.matchMedia("(prefers-color-scheme: dark)").matches
      ? "dark"
      : "light"
  }
  return theme
}

function applyTheme(resolved: ResolvedTheme) {
  if (typeof document === "undefined") return
  document.documentElement.classList.toggle("dark", resolved === "dark")
}

function readStoredTheme(): Theme {
  if (typeof window === "undefined") return "system"
  try {
    const v = localStorage.getItem(STORAGE_KEY)
    if (v === "light" || v === "dark") return v
    return "system"
  } catch {
    return "system"
  }
}

/**
 * 主题 hook。返回当前偏好（[theme]）、解析后的实际值（[resolvedTheme]）与
 * setter（[setTheme]）。
 *
 * 选 "system" 时会订阅 `prefers-color-scheme` 媒体查询，系统切换时自动跟随。
 */
export function useTheme() {
  const [theme, setThemeState] = useState<Theme>(() => readStoredTheme())
  const [resolvedTheme, setResolvedTheme] = useState<ResolvedTheme>(() =>
    resolveTheme(readStoredTheme()),
  )

  // theme 偏好变化时更新 DOM + 持久化
  useEffect(() => {
    const resolved = resolveTheme(theme)
    setResolvedTheme(resolved)
    applyTheme(resolved)
    try {
      if (theme === "system") {
        localStorage.removeItem(STORAGE_KEY)
      } else {
        localStorage.setItem(STORAGE_KEY, theme)
      }
    } catch {
      // 隐私模式 / quota 异常静默
    }
  }, [theme])

  // 选 system 时跟随系统切换
  useEffect(() => {
    if (theme !== "system" || typeof window === "undefined") return
    const mql = window.matchMedia("(prefers-color-scheme: dark)")
    const handler = (e: MediaQueryListEvent) => {
      const next: ResolvedTheme = e.matches ? "dark" : "light"
      setResolvedTheme(next)
      applyTheme(next)
    }
    mql.addEventListener("change", handler)
    return () => mql.removeEventListener("change", handler)
  }, [theme])

  const setTheme = useCallback((next: Theme) => {
    setThemeState(next)
  }, [])

  return { theme, resolvedTheme, setTheme }
}
