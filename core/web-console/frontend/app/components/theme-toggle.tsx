import { Moon, Sun } from "lucide-react"

import { Button } from "~/components/ui/button"
import { cn } from "~/lib/utils"
import { useTheme } from "~/lib/theme"

/**
 * 二态主题切换：light / dark。点击在两态间互换。
 *
 * - 切换瞬间走 View Transitions API（不支持的浏览器 fallback 到全局颜色过渡）
 * - 圆形扩散从鼠标点击点向四周扩开；touch / 键盘 enter 等无 client 坐标的交互
 *   会以视窗中心兜底
 * - 动画进行中按钮被锁定，避免狂点叠加多次切换
 */
export function ThemeToggle({ className }: { className?: string }) {
  const { theme, setTheme, isAnimating } = useTheme()
  const isDark = theme === "dark"
  const nextLabel = isDark ? "切换到浅色" : "切换到深色"

  return (
    <Button
      variant="ghost"
      size="icon-xs"
      className={cn("relative", className)}
      onClick={(e) => {
        // clientX/Y 在键盘 Enter 触发时会是 0；这种情况让 setTheme 走中心兜底
        const origin =
          e.clientX || e.clientY ? { x: e.clientX, y: e.clientY } : undefined
        setTheme(isDark ? "light" : "dark", origin)
      }}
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
