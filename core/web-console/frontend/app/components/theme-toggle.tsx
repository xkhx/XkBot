import { Moon, Sun } from "lucide-react"

import { Button } from "~/components/ui/button"
import { cn } from "~/lib/utils"
import { useTheme } from "~/lib/theme"

/**
 * 二态主题切换：light / dark。点击在两态间互换。
 *
 * 双图标 + transform 动画：sun / moon 互相错位，scale + rotate + opacity 同步切换，
 * 比单图标"突然换"更连贯。切换瞬间会触发全局颜色渐变（见 `lib/theme.ts`）。
 */
export function ThemeToggle({ className }: { className?: string }) {
  const { theme, setTheme } = useTheme()
  const isDark = theme === "dark"
  const nextLabel = isDark ? "切换到浅色" : "切换到深色"

  return (
    <Button
      variant="ghost"
      size="icon-xs"
      className={cn("relative", className)}
      onClick={() => setTheme(isDark ? "light" : "dark")}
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
