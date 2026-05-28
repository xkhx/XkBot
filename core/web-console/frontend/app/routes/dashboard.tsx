import { useEffect, useState } from "react"
import { NavLink, Outlet, useNavigate } from "react-router"
import {
  Activity,
  ChevronsUpDown,
  FileText,
  History,
  LogOut,
  Puzzle,
  Settings,
  ShieldCheck,
  SquareTerminal,
  Terminal,
  Timer,
  Users,
} from "lucide-react"

import { Button } from "~/components/ui/button"
import { Separator } from "~/components/ui/separator"
import { ThemeToggle } from "~/components/theme-toggle"
import { cn } from "~/lib/utils"
import { clearToken, getToken } from "~/lib/auth"
import { fetchStatus, UnauthorizedError, type StatusDto } from "~/lib/api"

export function meta() {
  return [{ title: "控制台 — XkBot" }]
}

const NAV_ITEMS = [
  { to: "/dashboard", label: "状态", icon: Activity, end: true },
  { to: "/dashboard/logs", label: "日志", icon: FileText, end: false },
  { to: "/dashboard/plugins", label: "插件", icon: Puzzle, end: false },
  { to: "/dashboard/groups", label: "群列表", icon: Users, end: false },
  { to: "/dashboard/permissions", label: "权限", icon: ShieldCheck, end: false },
  { to: "/dashboard/cooldowns", label: "冷却", icon: Timer, end: false },
  { to: "/dashboard/exec", label: "命令", icon: SquareTerminal, end: false },
  { to: "/dashboard/audit", label: "审计", icon: History, end: false },
  { to: "/dashboard/config", label: "配置", icon: Settings, end: false },
] as const

export default function DashboardLayout() {
  const navigate = useNavigate()
  const [status, setStatus] = useState<StatusDto | null>(null)
  const [statusError, setStatusError] = useState(false)

  // 守卫：未登录直接跳回登录页
  useEffect(() => {
    if (!getToken()) {
      navigate("/", { replace: true })
    }
  }, [navigate])

  // 5 秒轮询状态（壳层级，让侧栏的状态点常亮）
  useEffect(() => {
    let cancelled = false

    async function tick() {
      try {
        const s = await fetchStatus()
        if (!cancelled) {
          setStatus(s)
          setStatusError(false)
        }
      } catch (err) {
        if (cancelled) return
        if (err instanceof UnauthorizedError) {
          navigate("/", { replace: true })
          return
        }
        setStatusError(true)
      }
    }

    tick()
    const id = setInterval(tick, 5000)
    return () => {
      cancelled = true
      clearInterval(id)
    }
  }, [navigate])

  function handleLogout() {
    clearToken()
    navigate("/", { replace: true })
  }

  return (
    <div className="bg-background flex min-h-svh">
      {/* 侧边栏 */}
      <aside className="bg-card flex w-60 shrink-0 flex-col border-r">
        <div className="flex h-14 items-center gap-2.5 px-5">
          <div className="bg-primary text-primary-foreground flex size-7 items-center justify-center rounded-lg">
            <Terminal className="size-3.5" />
          </div>
          <div className="flex flex-col leading-tight">
            <span className="text-sm font-semibold tracking-tight">XkBot</span>
            <span className="text-muted-foreground text-[10px]">
              {status?.version ?? "—"}
            </span>
          </div>
        </div>

        <Separator />

        <nav className="flex flex-1 flex-col gap-0.5 px-3 py-3">
          {NAV_ITEMS.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.end}
              className={({ isActive }) =>
                cn(
                  "group flex items-center gap-2.5 rounded-md px-2.5 py-2 text-sm transition-colors",
                  isActive
                    ? "bg-secondary text-secondary-foreground"
                    : "text-muted-foreground hover:bg-muted hover:text-foreground",
                )
              }
            >
              <item.icon className="size-4" />
              {item.label}
            </NavLink>
          ))}
        </nav>

        <Separator />

        {/* 底部状态条 */}
        <div className="px-3 py-3">
          <div className="bg-muted/50 flex items-center justify-between rounded-md px-2.5 py-2 text-xs">
            <div className="flex items-center gap-2">
              <span
                className={cn(
                  "size-2 rounded-full transition-colors",
                  statusError
                    ? "bg-destructive animate-pulse"
                    : status?.running
                      ? "bg-emerald-500 shadow-[0_0_6px] shadow-emerald-500/60"
                      : "bg-muted-foreground",
                )}
              />
              <span className="text-muted-foreground">
                {statusError ? "离线" : status?.running ? "在线" : "等待"}
              </span>
            </div>
            <div className="flex items-center gap-0.5">
              <ThemeToggle />
              <Button
                variant="ghost"
                size="icon-xs"
                onClick={handleLogout}
                title="登出"
                aria-label="登出"
              >
                <LogOut className="size-3" />
              </Button>
            </div>
          </div>
        </div>
      </aside>

      {/* 主内容 */}
      <main className="min-w-0 flex-1">
        <Outlet context={{ status, statusError }} />
      </main>
    </div>
  )
}
