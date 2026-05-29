/**
 * 主题切换：light / dark 二态。
 *
 * 实现要点：
 * - 首次访问无持久化值时读 `prefers-color-scheme` 一次决定初始值并写入 localStorage；
 *   之后用户切换什么就是什么，不再订阅系统变化（避免行为难以预测）
 * - DOM 副作用统一在 [applyTheme] 里：给 `<html>` 加 / 删 `dark` class
 * - 切换动画分两条路径：
 *   1. **支持** [View Transitions API] 的浏览器（Chrome/Edge/Safari TP / 等）：
 *      用 `document.startViewTransition` 拍快照，再以点击点为圆心做 clip-path
 *      圆形扩散动画（约 480ms）。CSS 在 `app.css` 里
 *   2. **不支持** 的浏览器：fallback 到全局颜色 transition（`.theme-transition` class，280ms）
 * - 切换期间 `setTheme` 加锁：用户狂点不会叠加多次切换，必须等动画结束才能继续
 *
 * 防首屏 flash：本文件还导出 [THEME_INIT_SCRIPT]，以 `<script>` 形式同步注入到
 * `<head>` 顶部，确保首次渲染前 `dark` class 就位。
 */
import { useCallback, useEffect, useRef, useState } from "react"

export type Theme = "light" | "dark"
export type ResolvedTheme = Theme

const STORAGE_KEY = "xkbot.console.theme"
const TRANSITION_CLASS = "theme-transition"
const FALLBACK_DURATION_MS = 320
const VIEW_TRANSITION_DURATION_MS = 480

/** 切换原点（鼠标点击点）；不传则取视窗中心。 */
export interface SwitchOrigin {
  x: number
  y: number
}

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
    const prefersDark = window.matchMedia("(prefers-color-scheme: dark)").matches
    const initial: Theme = prefersDark ? "dark" : "light"
    try {
      localStorage.setItem(STORAGE_KEY, initial)
    } catch {
      /* 隐私模式 / quota 异常静默 */
    }
    return initial
  } catch {
    return "dark"
  }
}

/** 写入 origin 与 max-radius 到 `<html>` 的 CSS 变量，给 view-transition 动画用。 */
function setOriginVars(origin: SwitchOrigin) {
  const root = document.documentElement
  root.style.setProperty("--theme-vt-x", `${origin.x}px`)
  root.style.setProperty("--theme-vt-y", `${origin.y}px`)
  // 取四角中最远那个的距离，保证圆能盖满整个视窗
  const w = window.innerWidth
  const h = window.innerHeight
  const maxRadius = Math.hypot(
    Math.max(origin.x, w - origin.x),
    Math.max(origin.y, h - origin.y),
  )
  root.style.setProperty("--theme-vt-radius", `${maxRadius}px`)
}

/**
 * 主题 hook。返回当前偏好（[theme]）、解析值（与 [theme] 等价，保留字段名兼容
 * 旧调用方）、setter（[setTheme]）与 isAnimating 锁状态。
 *
 * `setTheme(next, origin?)`：
 * - origin 为可选鼠标坐标；提供后用来做圆形扩散动画的圆心
 * - 切换中 setTheme 会被忽略；动画结束后释放锁
 */
export function useTheme() {
  const [theme, setThemeState] = useState<Theme>(() => readStoredTheme())
  const [isAnimating, setIsAnimating] = useState(false)
  // 用 ref 避免闭包陷阱：setTheme 从外部的 onClick 里调用时取最新锁状态
  const animatingRef = useRef(false)

  // theme 变化时持久化（DOM 已由 setTheme 内部同步切好，这里只补 localStorage）
  useEffect(() => {
    try {
      localStorage.setItem(STORAGE_KEY, theme)
    } catch {
      /* 隐私模式 / quota 异常静默 */
    }
  }, [theme])

  const setTheme = useCallback((next: Theme, origin?: SwitchOrigin) => {
    // 锁定期间忽略后续调用；同主题切换也忽略
    if (animatingRef.current) return
    if (typeof document === "undefined") {
      setThemeState(next)
      return
    }

    const root = document.documentElement
    // TS lib.dom 里 `startViewTransition` 已是必选；旧 Safari/Firefox 实际不存在，
    // 用 `in` 运算符做运行时检测，比 `as any` 更收敛
    const supportsVT =
      "startViewTransition" in document &&
      typeof document.startViewTransition === "function"

    // 不支持 View Transitions：fallback 到全局颜色 transition
    if (!supportsVT) {
      animatingRef.current = true
      setIsAnimating(true)
      root.classList.add(TRANSITION_CLASS)
      applyTheme(next)
      setThemeState(next)
      window.setTimeout(() => {
        root.classList.remove(TRANSITION_CLASS)
        animatingRef.current = false
        setIsAnimating(false)
      }, FALLBACK_DURATION_MS)
      return
    }

    // 走 View Transitions API：以 origin（默认视窗中心）为圆心做扩散
    const safeOrigin: SwitchOrigin = origin ?? {
      x: window.innerWidth / 2,
      y: window.innerHeight / 2,
    }
    setOriginVars(safeOrigin)

    animatingRef.current = true
    setIsAnimating(true)
    const transition = document.startViewTransition(() => {
      // callback 必须同步改 DOM：在这里立刻 applyTheme，让快照拿到新主题色
      applyTheme(next)
      // React state 在下一帧批处理里跟上；DOM 已经先一步切换
      setThemeState(next)
    })

    const release = () => {
      animatingRef.current = false
      setIsAnimating(false)
    }
    transition.finished.then(release, release)
  }, [])

  return { theme, resolvedTheme: theme, setTheme, isAnimating }
}
