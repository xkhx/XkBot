/**
 * 主题切换：light / dark 二态。
 *
 * 实现要点：
 * - 首次访问无持久化值时读 `prefers-color-scheme` 一次决定初始值并写入 localStorage；
 *   之后用户切换什么就是什么，不再订阅系统变化（避免行为难以预测）
 * - DOM 副作用统一在 [applyTheme] 里：给 `<html>` 加 / 删 `dark` class
 * - 切换时给 `<html>` 临时挂 `theme-transition` class，配合 `app.css` 里的全局
 *   `transition` 规则实现颜色渐变（约 280ms），随后移除 class 恢复正常交互响应
 *
 * 防首屏 flash：本文件还导出 [THEME_INIT_SCRIPT]，以 `<script>` 形式同步注入到
 * `<head>` 顶部，确保首次渲染前 `dark` class 就位。
 */
import { useCallback, useEffect, useState } from "react"

export type Theme = "light" | "dark"
export type ResolvedTheme = Theme

const STORAGE_KEY = "xkbot.console.theme"
const TRANSITION_CLASS = "theme-transition"
const TRANSITION_DURATION_MS = 320

/**
 * 同步注入到 `<head>` 的初始化脚本：在 React 接管前先设好 `<html class="dark">`，
 * 避免主题切换时 light → dark 的瞬间闪烁。
 *
 * 优先读取 localStorage；若为空，则读 `prefers-color-scheme` 作为初值，并立即
 * 写回 localStorage，与 React 端的 useTheme 行为保持一致。
 */
export const THEME_INIT_SCRIPT = `
(function() {
  try {
    var stored = localStorage.getItem('${STORAGE_KEY}');
    if (stored !== 'light' && stored !== 'dark') {
      stored = window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
      localStorage.setItem('${STORAGE_KEY}', stored);
    }
    if (stored === 'dark') document.documentElement.classList.add('dark');
    else document.documentElement.classList.remove('dark');
  } catch (e) {
    /* SSR / 隐私模式下 localStorage 抛 SecurityError，静默 fallback 到深色 */
    document.documentElement.classList.add('dark');
  }
})();
`.trim()

function applyTheme(resolved: ResolvedTheme) {
  if (typeof document === "undefined") return
  document.documentElement.classList.toggle("dark", resolved === "dark")
}

function readStoredTheme(): Theme {
  if (typeof window === "undefined") return "dark"
  try {
    const v = localStorage.getItem(STORAGE_KEY)
    if (v === "light" || v === "dark") return v
    // 首次访问：读系统偏好作为初值
    const prefersDark = window.matchMedia("(prefers-color-scheme: dark)").matches
    const initial: Theme = prefersDark ? "dark" : "light"
    try {
      localStorage.setItem(STORAGE_KEY, initial)
    } catch {
      // 隐私模式 / quota 异常静默
    }
    return initial
  } catch {
    return "dark"
  }
}

/**
 * 触发一次全局颜色渐变：在 `<html>` 临时挂 [TRANSITION_CLASS]，配合 `app.css`
 * 里的 `.theme-transition *` 规则让所有元素的颜色 / 边框 / 阴影同步过渡。
 *
 * 使用 setTimeout 而非 transitionend：跨多元素 transition 难判定终点；
 * 用固定时长清理足够稳健，且和 CSS 里的 `280ms` 留 40ms 余量。
 */
let cleanupTimer: ReturnType<typeof setTimeout> | null = null
function triggerTransition() {
  if (typeof document === "undefined") return
  const root = document.documentElement
  root.classList.add(TRANSITION_CLASS)
  if (cleanupTimer !== null) clearTimeout(cleanupTimer)
  cleanupTimer = setTimeout(() => {
    root.classList.remove(TRANSITION_CLASS)
    cleanupTimer = null
  }, TRANSITION_DURATION_MS)
}

/**
 * 主题 hook。返回当前偏好（[theme]）、解析值（与 [theme] 等价，保留字段名兼容
 * 旧调用方）与 setter（[setTheme]）。
 */
export function useTheme() {
  const [theme, setThemeState] = useState<Theme>(() => readStoredTheme())

  // theme 变化时更新 DOM + 持久化
  useEffect(() => {
    applyTheme(theme)
    try {
      localStorage.setItem(STORAGE_KEY, theme)
    } catch {
      // 隐私模式 / quota 异常静默
    }
  }, [theme])

  const setTheme = useCallback((next: Theme) => {
    // 仅在用户主动切换时启用渐变；首次 mount 由初始化脚本同步生效，不需要动画
    triggerTransition()
    setThemeState(next)
  }, [])

  return { theme, resolvedTheme: theme, setTheme }
}
