import { Monitor, Moon, Sun } from "lucide-react"

import { Button } from "~/components/ui/button"
import { useTheme, type Theme } from "~/lib/theme"

/**
 * 三态主题切换按钮。
 *
 * 点击轮转：system → light → dark → system…
 *
 * 图标显示当前**偏好**而非"解析后"：
 * - `system` → 显示器图标（突出"跟随系统"语义）
 * - `light` → 太阳
 * - `dark` → 月亮
 *
 * 设计 trade-off：不做下拉菜单，省一个 popover 依赖 + 一次点击就能切下一个，
 * 配合 title 提示足够清楚。
 */
const NEXT_THEME: Record<Theme, Theme> = {
  system: "light",
  light: "dark",
  dark: "system",
}

const THEME_LABEL: Record<Theme, string> = {
  system: "跟随系统",
  light: "浅色",
  dark: "深色",
}

export function ThemeToggle({ className }: { className?: string }) {
  const { theme, setTheme } = useTheme()
  const Icon = theme === "system" ? Monitor : theme === "light" ? Sun : Moon
  const next = NEXT_THEME[theme]
  return (
    <Button
      variant="ghost"
      size="icon-xs"
      className={className}
      onClick={() => setTheme(next)}
      title={`主题：${THEME_LABEL[theme]}（点击切换为${THEME_LABEL[next]}）`}
      aria-label={`切换主题，当前 ${THEME_LABEL[theme]}`}
    >
      <Icon className="size-3" />
    </Button>
  )
}
