import { Monitor, Moon, Sun } from "lucide-react"

import { Button } from "~/components/ui/button"
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuRadioGroup,
  DropdownMenuRadioItem,
  DropdownMenuTrigger,
} from "~/components/ui/dropdown-menu"
import { cn } from "~/lib/utils"
import { useTheme, type Theme } from "~/lib/theme"

/**
 * 三态主题切换：light / dark / system 分别一项，配 ✓ 标记当前选项。
 *
 * 触发器图标根据**当前实际渲染**（resolvedTheme）显示 sun / moon，
 * 切换时旋转 + 淡入淡出动画分离两态视觉。`system` 偏好下图标跟随系统主题，
 * 但下拉菜单里仍能看到 system 项被选中。
 */
const THEME_LABEL: Record<Theme, string> = {
  system: "跟随系统",
  light: "浅色",
  dark: "深色",
}

export function ThemeToggle({ className }: { className?: string }) {
  const { theme, resolvedTheme, setTheme } = useTheme()

  return (
    <DropdownMenu>
      <DropdownMenuTrigger asChild>
        <Button
          variant="ghost"
          size="icon-xs"
          className={cn("relative", className)}
          aria-label={`切换主题，当前 ${THEME_LABEL[theme]}`}
          title={`主题：${THEME_LABEL[theme]}`}
        >
          {/* 双图标 + transform 动画：sun / moon 互相错位，用 transition 旋转 + 透明度切换。
              比单个图标"突然换"更连贯。 */}
          <Sun
            className={cn(
              "size-3 transition-all duration-200",
              resolvedTheme === "dark"
                ? "scale-0 -rotate-90 opacity-0"
                : "scale-100 rotate-0 opacity-100",
            )}
          />
          <Moon
            className={cn(
              "absolute size-3 transition-all duration-200",
              resolvedTheme === "dark"
                ? "scale-100 rotate-0 opacity-100"
                : "scale-0 rotate-90 opacity-0",
            )}
          />
        </Button>
      </DropdownMenuTrigger>
      <DropdownMenuContent align="end" sideOffset={6}>
        <DropdownMenuRadioGroup
          value={theme}
          onValueChange={(v) => setTheme(v as Theme)}
        >
          <DropdownMenuRadioItem value="system">
            <Monitor className="size-3.5" />
            <span>跟随系统</span>
          </DropdownMenuRadioItem>
          <DropdownMenuRadioItem value="light">
            <Sun className="size-3.5" />
            <span>浅色</span>
          </DropdownMenuRadioItem>
          <DropdownMenuRadioItem value="dark">
            <Moon className="size-3.5" />
            <span>深色</span>
          </DropdownMenuRadioItem>
        </DropdownMenuRadioGroup>
      </DropdownMenuContent>
    </DropdownMenu>
  )
}
