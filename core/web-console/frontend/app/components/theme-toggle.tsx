import { useEffect, useRef } from "react"
import { Moon, Sun } from "lucide-react"

import { Button } from "~/components/ui/button"
import { cn } from "~/lib/utils"
import { useTheme } from "~/lib/theme"

const SPIN_DURATION_MS = 500

/**
 * 二态主题切换：light / dark。点击在两态间互换。
 *
 * - 切换瞬间走 View Transitions API（不支持的浏览器 fallback 到全局颜色过渡）
 * - 圆形扩散从鼠标点击点向四周扩开；touch / 键盘 enter 等无 client 坐标的交互
 *   会以视窗中心兜底
 * - 按钮自身一次 360° 旋转 + 微缩放反馈
 * - 动画进行中按钮被锁定，避免狂点叠加多次切换
 */
export function ThemeToggle({ className }: { className?: string }) {
  const { theme, setTheme, isAnimating } = useTheme()
  const isDark = theme === "dark"
  const nextLabel = isDark ? "切换到浅色" : "切换到深色"
  const btnRef = useRef<HTMLButtonElement>(null)
  const spinTimerRef = useRef<number | null>(null)

  // 卸载时清掉挂起的 spin timer，避免回调操作已 detach 的节点
  useEffect(() => {
    return () => {
      if (spinTimerRef.current !== null) {
        window.clearTimeout(spinTimerRef.current)
      }
    }
  }, [])

  function handleClick(e: React.MouseEvent<HTMLButtonElement>) {
    // 触发按钮自身一次旋转动画：临时挂 [data-theme-spin]，动画结束后摘掉
    // 防止重复触发：先清掉之前的 timer + 移除属性，强制 reflow 一次重启 keyframes
    const btn = btnRef.current
    if (btn) {
      if (spinTimerRef.current !== null) {
        window.clearTimeout(spinTimerRef.current)
        spinTimerRef.current = null
      }
      btn.removeAttribute("data-theme-spin")
      // eslint-disable-next-line @typescript-eslint/no-unused-expressions
      btn.offsetWidth // 触发 reflow，让 animation 能从头播
      btn.setAttribute("data-theme-spin", "")
      spinTimerRef.current = window.setTimeout(() => {
        // 卸载后 btnRef.current 为 null；用闭包里的 btn 引用也要判空兜底
        btnRef.current?.removeAttribute("data-theme-spin")
        spinTimerRef.current = null
      }, SPIN_DURATION_MS)
    }

    // clientX/Y 在键盘 Enter 触发时会是 0；这种情况让 setTheme 走中心兜底
    const origin =
      e.clientX || e.clientY ? { x: e.clientX, y: e.clientY } : undefined
    setTheme(isDark ? "light" : "dark", origin)
  }

  return (
    <Button
      ref={btnRef}
      variant="ghost"
      size="icon-xs"
      className={cn("relative", className)}
      onClick={handleClick}
      disabled={isAnimating}
      aria-label={nextLabel}
      title={nextLabel}
    >
      <Sun
        className={cn(
          "size-3 transition-all duration-200",
          isDark
            ? "scale-0 -rotate-90 opacity-0"
            : "scale-100 rotate-0 opacity-100",
        )}
      />
      <Moon
        className={cn(
          "absolute size-3 transition-all duration-200",
          isDark
            ? "scale-100 rotate-0 opacity-100"
            : "scale-0 rotate-90 opacity-0",
        )}
      />
    </Button>
  )
}
