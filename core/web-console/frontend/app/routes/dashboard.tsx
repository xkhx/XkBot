import { useEffect, useState } from "react"
import { NavLink, Outlet, useNavigate } from "react-router"
import {
  Activity,
  FileText,
  History,
  KeyRound,
  LogOut,
  PanelLeftClose,
  PanelLeftOpen,
  Puzzle,
  Settings,
  ShieldCheck,
  SquareTerminal,
  Terminal,
  Timer,
  User,
  UserCog,
  Users,
  UsersRound,
} from "lucide-react"

import { Button } from "~/components/ui/button"
import { Separator } from "~/components/ui/separator"
import { Badge } from "~/components/ui/badge"
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from "~/components/ui/alert-dialog"
import { Input } from "~/components/ui/input"
import { Label } from "~/components/ui/label"
import { ThemeToggle } from "~/components/theme-toggle"
import { toast } from "~/components/toast"
import { cn } from "~/lib/utils"
import { clearToken, getToken } from "~/lib/auth"
import { useSidebarCollapsed } from "~/lib/sidebar"
import { useVisibleInterval } from "~/lib/useVisibleInterval"
import {
  changeOwnPassword,
  fetchMe,
  fetchStatus,
  logout,
  UnauthorizedError,
  type MeDto,
  type StatusDto,
} from "~/lib/api"

export function meta() {
  return [{ title: "控制台 — XkBot" }]
}

interface NavItem {
  to: string
  label: string
  icon: typeof Activity
  end: boolean
  /** 仅这些角色可见；不指定则全员可见。 */
  requireRole?: "admin"
}

const NAV_ITEMS: readonly NavItem[] = [
  { to: "/dashboard", label: "状态", icon: Activity, end: true },
  { to: "/dashboard/logs", label: "日志", icon: FileText, end: false },
  { to: "/dashboard/plugins", label: "插件", icon: Puzzle, end: false },
  { to: "/dashboard/groups", label: "群列表", icon: Users, end: false },
  { to: "/dashboard/permissions", label: "权限", icon: ShieldCheck, end: false },
  { to: "/dashboard/cooldowns", label: "冷却", icon: Timer, end: false },
  { to: "/dashboard/exec", label: "命令", icon: SquareTerminal, end: false, requireRole: "admin" },
  { to: "/dashboard/audit", label: "审计", icon: History, end: false },
  { to: "/dashboard/config", label: "配置", icon: Settings, end: false, requireRole: "admin" },
  { to: "/dashboard/account", label: "我的账号", icon: User, end: false },
  { to: "/dashboard/accounts", label: "账号", icon: UsersRound, end: false, requireRole: "admin" },
] as const

export default function DashboardLayout() {
  const navigate = useNavigate()
  const [status, setStatus] = useState<StatusDto | null>(null)
  const [statusError, setStatusError] = useState(false)
  const [me, setMe] = useState<MeDto | null>(null)
  const [collapsed, toggleCollapsed] = useSidebarCollapsed()

  // 守卫：未登录直接跳回登录页
  useEffect(() => {
    if (!getToken()) {
      navigate("/", { replace: true })
    }
  }, [navigate])

  // 拉 me 一次：登录后必须知道当前角色才能渲染侧栏
  useEffect(() => {
    let cancelled = false
    ;(async () => {
      try {
        const m = await fetchMe()
        if (!cancelled) setMe(m)
      } catch (err) {
        if (cancelled) return
        if (err instanceof UnauthorizedError) {
          clearToken()
          navigate("/", { replace: true })
        }
      }
    })()
    return () => {
      cancelled = true
    }
  }, [navigate])

  // 5 秒轮询状态（壳层级，让侧栏的状态点常亮）；切到后台 tab 时自动停止省请求
  useVisibleInterval(async () => {
    try {
      const s = await fetchStatus()
      setStatus(s)
      setStatusError(false)
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      setStatusError(true)
    }
  }, 5000)

  async function handleLogout() {
    // 服务端吊销 session；忽略失败（最多就是 session 留空记录，下次过期清理会处理）
    await logout().catch(() => {})
    clearToken()
    navigate("/", { replace: true })
  }

  // 按 role 过滤可见菜单；me 还没拉到时把要求 admin 的项隐藏，避免短暂闪烁
  // superadmin 是 admin 的超集，requireRole=admin 时也对其放行
  const visibleNav = NAV_ITEMS.filter(
    (item) =>
      !item.requireRole ||
      me?.role === item.requireRole ||
      (item.requireRole === "admin" && me?.role === "superadmin"),
  )

  return (
    <div className="bg-background flex min-h-svh">
      {/* 侧边栏：sticky 固定在视窗左侧，主区独立滚动；宽度展开/收起带 200ms 过渡 */}
      <aside
        className={cn(
          "bg-card sticky top-0 flex h-svh shrink-0 flex-col border-r",
          "transition-[width] duration-200 ease-out",
          collapsed ? "w-14" : "w-60",
        )}
      >
        <div
          className={cn(
            "flex h-14 items-center gap-2.5",
            collapsed ? "justify-center px-2" : "px-5",
          )}
        >
          <div className="bg-primary text-primary-foreground flex size-7 shrink-0 items-center justify-center rounded-lg">
            <Terminal className="size-3.5" />
          </div>
          {!collapsed && (
            <div className="flex min-w-0 flex-col leading-tight">
              <span className="text-sm font-semibold tracking-tight">XkBot</span>
              <span className="text-muted-foreground truncate text-[10px]">
                {status?.version ?? "—"}
              </span>
            </div>
          )}
        </div>

        <Separator />

        <nav
          className={cn(
            "flex flex-1 flex-col gap-0.5 py-3",
            collapsed ? "px-2" : "px-3",
          )}
        >
          {visibleNav.map((item) => (
            <NavLink
              key={item.to}
              to={item.to}
              end={item.end}
              title={collapsed ? item.label : undefined}
              className={({ isActive }) =>
                cn(
                  "group flex items-center gap-2.5 rounded-md text-sm transition-colors",
                  collapsed ? "justify-center px-0 py-2" : "px-2.5 py-2",
                  isActive
                    ? "bg-secondary text-secondary-foreground"
                    : "text-muted-foreground hover:bg-muted hover:text-foreground",
                )
              }
            >
              <item.icon className="size-4 shrink-0" />
              {!collapsed && <span className="truncate">{item.label}</span>}
            </NavLink>
          ))}
        </nav>

        <Separator />

        {/* 用户胶囊：用户名 + 角色徽章 + 改密码 / 登出（收起态精简为单列图标） */}
        <UserPanel
          me={me}
          status={status}
          statusError={statusError}
          onLogout={handleLogout}
          collapsed={collapsed}
        />

        <Separator />

        {/* 折叠按钮：底部独立一行，全宽显示 */}
        <div className={cn("py-2", collapsed ? "px-2" : "px-3")}>
          <Button
            variant="ghost"
            size="sm"
            onClick={toggleCollapsed}
            title={collapsed ? "展开侧栏" : "收起侧栏"}
            aria-label={collapsed ? "展开侧栏" : "收起侧栏"}
            className={cn(
              "text-muted-foreground hover:text-foreground w-full",
              collapsed ? "justify-center px-0" : "justify-start",
            )}
          >
            {collapsed ? (
              <PanelLeftOpen className="size-4" />
            ) : (
              <>
                <PanelLeftClose className="size-4" />
                <span>收起</span>
              </>
            )}
          </Button>
        </div>
      </aside>

      {/* 主内容：独立滚动区，避免侧栏被一起带走 */}
      <main className="h-svh min-w-0 flex-1 overflow-y-auto">
        <Outlet context={{ status, statusError, me }} />
      </main>
    </div>
  )
}

// ---------------- 用户胶囊 ----------------

function UserPanel({
  me,
  status,
  statusError,
  onLogout,
  collapsed,
}: {
  me: MeDto | null
  status: StatusDto | null
  statusError: boolean
  onLogout: () => void
  collapsed: boolean
}) {
  const [pwOpen, setPwOpen] = useState(false)

  const statusDot = (
    <span
      className={cn(
        "size-2 rounded-full transition-colors",
        statusError
          ? "bg-destructive animate-pulse"
          : status?.running
            ? "bg-emerald-500 shadow-[0_0_6px] shadow-emerald-500/60"
            : "bg-muted-foreground",
      )}
      title={statusError ? "离线" : status?.running ? "在线" : "等待"}
    />
  )

  const statusLabel = statusError ? "离线" : status?.running ? "在线" : "等待"

  // 改密 + 登出 按钮在两种态下复用，避免重复定义
  const changePwBtn = me && (
    <Button
      variant="ghost"
      size="icon-xs"
      onClick={() => setPwOpen(true)}
      title="修改密码"
      aria-label="修改密码"
    >
      <KeyRound className="size-3" />
    </Button>
  )

  const logoutBtn = (
    <AlertDialog>
      <AlertDialogTrigger asChild>
        <Button
          variant="ghost"
          size="icon-xs"
          title="登出"
          aria-label="登出"
        >
          <LogOut className="size-3" />
        </Button>
      </AlertDialogTrigger>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>退出登录？</AlertDialogTitle>
          <AlertDialogDescription>
            当前 session 将被吊销，需要重新输入用户名密码登录。
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>取消</AlertDialogCancel>
          <AlertDialogAction variant="default" onClick={onLogout}>
            退出
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  )

  if (collapsed) {
    // 收起态：单列垂直堆叠 状态点 + 主题 + 改密 + 登出
    // 用户名 / 角色徽章通过原生 title 提示，hover 即可看到
    return (
      <div
        className="flex flex-col items-center gap-1 px-2 py-3"
        title={me ? `${me.username} · ${me.role}` : undefined}
      >
        <div className="flex h-6 items-center justify-center" title={statusLabel}>
          {statusDot}
        </div>
        <ThemeToggle />
        {changePwBtn}
        {logoutBtn}
        <ChangePasswordDialog open={pwOpen} onOpenChange={setPwOpen} />
      </div>
    )
  }

  return (
    <div className="space-y-2 px-3 py-3">
      {/* 用户名 + 角色徽章 */}
      {me && (
        <div className="bg-muted/40 flex items-center gap-2 rounded-md px-2.5 py-2">
          <UserCog className="text-muted-foreground size-3.5 shrink-0" />
          <span className="truncate text-xs font-medium">{me.username}</span>
          <Badge
            variant="outline"
            className={cn(
              "ml-auto h-4 shrink-0 px-1.5 font-mono text-[9px]",
              me.role === "superadmin"
                ? "border-amber-500/40 text-amber-700 dark:border-amber-400/40 dark:text-amber-300"
                : me.role === "admin"
                  ? "border-sky-500/30 text-sky-700 dark:text-sky-300"
                  : "border-muted-foreground/30 text-muted-foreground",
            )}
          >
            {me.role}
          </Badge>
        </div>
      )}

      {/* 状态条：在线/离线点 + 主题 + 改密 + 登出 */}
      <div className="bg-muted/50 flex items-center justify-between rounded-md px-2.5 py-2 text-xs">
        <div className="flex items-center gap-2">
          {statusDot}
          <span className="text-muted-foreground">{statusLabel}</span>
        </div>
        <div className="flex items-center gap-0.5">
          <ThemeToggle />
          {changePwBtn}
          {logoutBtn}
        </div>
      </div>

      <ChangePasswordDialog open={pwOpen} onOpenChange={setPwOpen} />
    </div>
  )
}

// ---------------- 改密码对话框 ----------------

function ChangePasswordDialog({
  open,
  onOpenChange,
}: {
  open: boolean
  onOpenChange: (v: boolean) => void
}) {
  const navigate = useNavigate()
  const [oldPw, setOldPw] = useState("")
  const [newPw, setNewPw] = useState("")
  const [confirmPw, setConfirmPw] = useState("")
  const [submitting, setSubmitting] = useState(false)

  function reset() {
    setOldPw("")
    setNewPw("")
    setConfirmPw("")
  }

  async function submit() {
    if (!oldPw) {
      toast.error("请填写当前密码")
      return
    }
    if (newPw.length < 10) {
      toast.error("新密码至少 10 位")
      return
    }
    if (newPw !== confirmPw) {
      toast.error("两次新密码不一致")
      return
    }
    setSubmitting(true)
    try {
      const r = await changeOwnPassword(oldPw, newPw)
      if (!r.ok) {
        toast.error(r.message || "修改失败")
      } else {
        toast.success(r.message || "密码已修改")
        reset()
        onOpenChange(false)
      }
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        clearToken()
        navigate("/", { replace: true })
        return
      }
      toast.error((err as Error).message)
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <AlertDialog open={open} onOpenChange={(v) => { if (!v) reset(); onOpenChange(v) }}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>修改密码</AlertDialogTitle>
          <AlertDialogDescription>
            修改成功后，本设备保持登录，其它设备的会话将被吊销。
          </AlertDialogDescription>
        </AlertDialogHeader>
        <div className="space-y-3">
          <div className="space-y-1.5">
            <Label htmlFor="cp-old">当前密码</Label>
            <Input
              id="cp-old"
              type="password"
              autoComplete="current-password"
              value={oldPw}
              onChange={(e) => setOldPw(e.target.value)}
              disabled={submitting}
            />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="cp-new">新密码（至少 10 位 / 含两类字符）</Label>
            <Input
              id="cp-new"
              type="password"
              autoComplete="new-password"
              value={newPw}
              onChange={(e) => setNewPw(e.target.value)}
              disabled={submitting}
            />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="cp-confirm">确认新密码</Label>
            <Input
              id="cp-confirm"
              type="password"
              autoComplete="new-password"
              value={confirmPw}
              onChange={(e) => setConfirmPw(e.target.value)}
              disabled={submitting}
            />
          </div>
        </div>
        <AlertDialogFooter>
          <AlertDialogCancel disabled={submitting}>取消</AlertDialogCancel>
          <AlertDialogAction
            onClick={(e) => {
              e.preventDefault()
              submit()
            }}
            disabled={submitting}
            className="bg-primary text-primary-foreground hover:bg-primary/90"
          >
            保存
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  )
}
