import { useEffect, useMemo, useState } from "react"
import { useNavigate } from "react-router"
import {
  KeyRound,
  Loader2,
  Plus,
  Search,
  ShieldCheck,
  ShieldOff,
  Trash2,
  UserCog,
  UsersRound,
} from "lucide-react"

import { Card, CardContent, CardHeader, CardTitle } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Button } from "~/components/ui/button"
import { Input } from "~/components/ui/input"
import { Label } from "~/components/ui/label"
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select"
import { Separator } from "~/components/ui/separator"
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
import { toast } from "~/components/toast"
import { cn } from "~/lib/utils"
import { clearToken } from "~/lib/auth"
import { formatAbsolute, formatRelative } from "~/lib/format"
import {
  createAccount,
  deleteAccount,
  fetchAccounts,
  fetchMe,
  resetAccountPassword,
  updateAccountRole,
  UnauthorizedError,
  type AccountDto,
  type MeDto,
} from "~/lib/api"

/**
 * 三级权限的可写顺序（值越大权限越高），与后端 [AccountStore.ROLE_RANK] 对齐。
 * 用于前端做"是否有权操作目标"的可视化判断（按钮是否显示 / 禁用），
 * 后端有相同规则做最终兜底。
 */
const ROLE_RANK: Record<string, number> = {
  user: 1,
  admin: 2,
  superadmin: 3,
}

export function meta() {
  return [{ title: "账号 — XkBot" }]
}

export default function AccountsPage() {
  const navigate = useNavigate()
  const [me, setMe] = useState<MeDto | null>(null)
  const [accounts, setAccounts] = useState<AccountDto[] | null>(null)
  const [loading, setLoading] = useState(false)
  const [search, setSearch] = useState("")

  // 路由保护：非 admin 直接跳回 /dashboard；尚未拉到 me 时先 loading
  useEffect(() => {
    let cancelled = false
    ;(async () => {
      try {
        const m = await fetchMe()
        if (cancelled) return
        if (m.role !== "admin") {
          navigate("/dashboard", { replace: true })
          return
        }
        setMe(m)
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

  async function refresh() {
    setLoading(true)
    try {
      const list = await fetchAccounts()
      setAccounts(list)
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        clearToken()
        navigate("/", { replace: true })
        return
      }
      toast.error((err as Error).message)
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    if (me) refresh()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [me])

  // 防自锁：删除 / 降级最后一个 superadmin 时禁用按钮，前端 + 后端双校验
  const adminCount = useMemo(
    () => (accounts ?? []).filter((a) => a.role === "admin" || a.role === "superadmin").length,
    [accounts],
  )
  const superadminCount = useMemo(
    () => (accounts ?? []).filter((a) => a.role === "superadmin").length,
    [accounts],
  )

  /** 按用户名 / 角色 大小写不敏感过滤。 */
  const visibleAccounts = useMemo(() => {
    if (!accounts) return null
    const q = search.trim().toLowerCase()
    if (!q) return accounts
    return accounts.filter(
      (a) => a.username.toLowerCase().includes(q) || a.role.includes(q),
    )
  }, [accounts, search])

  if (!me) {
    return (
      <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
        <Card>
          <CardContent className="flex items-center justify-center gap-2 py-16">
            <Loader2 className="size-4 animate-spin" />
            <span className="text-muted-foreground text-sm">加载中…</span>
          </CardContent>
        </Card>
      </div>
    )
  }

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header className="flex items-end justify-between gap-4">
        <div>
          <h1 className="text-foreground flex items-center gap-2 text-2xl font-semibold tracking-tight">
            <UsersRound className="size-5" /> 账号管理
          </h1>
          <p className="text-muted-foreground mt-1 text-sm">
            创建、删除、升降角色、重置密码。共 {accounts?.length ?? "—"} 个账号；
            管理员 {adminCount}（其中超管 {superadminCount}）
          </p>
        </div>
        <CreateAccountButton me={me} onCreated={refresh} />
      </header>

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center justify-between gap-2 text-sm font-medium">
            <span>账号列表</span>
            {accounts && accounts.length > 0 ? (
              <div className="flex items-center gap-2">
                <Search className="text-muted-foreground size-3.5" />
                <Input
                  value={search}
                  onChange={(e) => setSearch(e.target.value)}
                  placeholder="搜索用户名 / 角色..."
                  className="h-7 w-44 text-xs"
                />
                {search && (
                  <span className="text-muted-foreground text-xs">
                    {visibleAccounts?.length ?? 0} / {accounts.length}
                  </span>
                )}
              </div>
            ) : null}
          </CardTitle>
        </CardHeader>
        <Separator />
        <CardContent className="p-0">
          {loading && accounts === null ? (
            <div className="flex items-center justify-center gap-2 py-16">
              <Loader2 className="size-4 animate-spin" />
              <span className="text-muted-foreground text-sm">加载中…</span>
            </div>
          ) : !accounts || accounts.length === 0 ? (
            <div className="text-muted-foreground py-16 text-center text-sm">
              暂无账号
            </div>
          ) : visibleAccounts && visibleAccounts.length === 0 ? (
            <div className="text-muted-foreground py-12 text-center text-sm">
              无匹配账号
            </div>
          ) : (
            <ul>
              {(visibleAccounts ?? []).map((a, i) => (
                <AccountRow
                  key={a.id}
                  account={a}
                  me={me}
                  isSelf={a.id === me.id}
                  isLastSuperadmin={a.role === "superadmin" && superadminCount <= 1}
                  topBorder={i > 0}
                  onChanged={refresh}
                />
              ))}
            </ul>
          )}
        </CardContent>
      </Card>
    </div>
  )
}

function AccountRow({
  account,
  me,
  isSelf,
  isLastSuperadmin,
  topBorder,
  onChanged,
}: {
  account: AccountDto
  me: MeDto
  isSelf: boolean
  isLastSuperadmin: boolean
  topBorder: boolean
  onChanged: () => Promise<void>
}) {
  const [resetOpen, setResetOpen] = useState(false)
  const isSuperadmin = account.role === "superadmin"
  const isAdmin = account.role === "admin"

  // 是否能操作此账号：me 严格高于 account 的 rank（同级互不能操作）
  const canManage = ROLE_RANK[me.role] > ROLE_RANK[account.role]

  // 升降级目标：me 能赋予的角色集合（不含 account.role 当前值）
  const availableRoles: Array<"user" | "admin" | "superadmin"> = []
  if (canManage) {
    if (me.role === "superadmin") {
      // superadmin 可设置 user/admin/superadmin（含同级）
      const all: Array<"user" | "admin" | "superadmin"> = ["user", "admin", "superadmin"]
      availableRoles.push(...all.filter((r) => r !== account.role))
    } else if (me.role === "admin") {
      // admin 只能赋予 user（严格低于）；若 account 已是 user，则无可改角色
      // 实际上 admin 操作 user 时唯一可选目标就是 user → 等于不可改 → 不显示按钮
      // 这里留空数组，UI 不显示升降级按钮
    }
  }

  async function handleSetRole(role: "user" | "admin" | "superadmin") {
    if (isSuperadmin && role !== "superadmin" && isLastSuperadmin) {
      toast.error("不能降级最后一个超级管理员")
      return
    }
    try {
      const r = await updateAccountRole(account.id, role)
      if (!r.ok) {
        toast.error(r.message || "更新失败")
        return
      }
      toast.success(r.message || "角色已更新")
      await onChanged()
    } catch (err) {
      toast.error((err as Error).message)
    }
  }

  async function handleDelete() {
    if (isSelf) {
      toast.error("不能删除自己")
      return
    }
    if (isSuperadmin && isLastSuperadmin) {
      toast.error("不能删除最后一个超级管理员")
      return
    }
    try {
      const r = await deleteAccount(account.id)
      if (!r.ok) {
        toast.error(r.message || "删除失败")
        return
      }
      toast.success(r.message || "已删除")
      await onChanged()
    } catch (err) {
      toast.error((err as Error).message)
    }
  }

  return (
    <li
      className={cn(
        "flex items-center gap-3 px-4 py-3",
        topBorder && "border-border border-t",
      )}
    >
      <UserCog className="text-muted-foreground size-4 shrink-0" />
      <div className="min-w-0 flex-1">
        <div className="flex items-center gap-2">
          <span className="text-foreground truncate text-sm font-medium font-mono">
            {account.username}
          </span>
          {isSelf && (
            <Badge variant="secondary" className="h-4 px-1.5 text-[9px]">
              当前
            </Badge>
          )}
          <Badge
            variant="outline"
            className={cn(
              "h-4 px-1.5 font-mono text-[9px]",
              isSuperadmin
                ? "border-amber-500/40 text-amber-700 dark:border-amber-400/40 dark:text-amber-300"
                : isAdmin
                  ? "border-sky-500/30 text-sky-700 dark:text-sky-300"
                  : "border-muted-foreground/30 text-muted-foreground",
            )}
          >
            {account.role}
          </Badge>
        </div>
        <p className="text-muted-foreground mt-0.5 text-xs">
          <span title={formatAbsolute(account.createdAt)}>
            创建于 {formatRelative(account.createdAt)}
          </span>
          {account.lastLoginAt ? (
            <>
              {" · "}
              <span title={formatAbsolute(account.lastLoginAt)}>
                上次登录 {formatRelative(account.lastLoginAt)}
              </span>
            </>
          ) : (
            " · 从未登录"
          )}
        </p>
      </div>

      {/* 改角色：dropdown 选目标。无可改目标时不显示。 */}
      {availableRoles.length > 0 && (
        <Select onValueChange={(v) => handleSetRole(v as typeof availableRoles[number])}>
          <SelectTrigger size="sm" className="w-28">
            <SelectValue placeholder="改角色" />
          </SelectTrigger>
          <SelectContent>
            {availableRoles.map((r) => (
              <SelectItem
                key={r}
                value={r}
                disabled={
                  // 防自锁：若当前是最后一个 superadmin，不能选其它角色
                  isSuperadmin && isLastSuperadmin && r !== "superadmin"
                }
              >
                设为 {r}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      )}

      {/* 重置密码：canManage 才显示 */}
      {canManage && (
        <Button
          variant="ghost"
          size="sm"
          onClick={() => setResetOpen(true)}
          title="重置密码"
        >
          <KeyRound className="size-3.5" />
          重置
        </Button>
      )}

      {/* 删除：canManage 且非自己 才显示 */}
      {canManage && !isSelf && (
        <AlertDialog>
          <AlertDialogTrigger asChild>
            <Button
              variant="ghost"
              size="icon-xs"
              disabled={isSuperadmin && isLastSuperadmin}
              title={
                isSuperadmin && isLastSuperadmin
                  ? "不能删除最后一个超级管理员"
                  : "删除账号"
              }
              aria-label="删除账号"
            >
              <Trash2 className="size-3 text-destructive" />
            </Button>
          </AlertDialogTrigger>
          <AlertDialogContent>
            <AlertDialogHeader>
              <AlertDialogTitle>
                删除账号「{account.username}」？
              </AlertDialogTitle>
              <AlertDialogDescription>
                <span className="text-foreground/90 block">
                  该账号的所有 session 也会被清除，操作不可逆。
                </span>
              </AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel>取消</AlertDialogCancel>
              <AlertDialogAction onClick={handleDelete}>
                确认删除
              </AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
      )}

      <ResetPasswordDialog
        account={account}
        open={resetOpen}
        onOpenChange={setResetOpen}
        onSuccess={onChanged}
      />
    </li>
  )
}

function CreateAccountButton({ me, onCreated }: { me: MeDto; onCreated: () => Promise<void> }) {
  const [open, setOpen] = useState(false)
  const [username, setUsername] = useState("")
  const [password, setPassword] = useState("")
  const [role, setRole] = useState<"admin" | "user" | "superadmin">("user")
  const [submitting, setSubmitting] = useState(false)

  // 当前操作者能创建哪些角色：
  // - admin 只能创建 user（不能创建同级 admin / 上级 superadmin）
  // - superadmin 可创建 user / admin / superadmin
  const allowedRoles: Array<"user" | "admin" | "superadmin"> =
    me.role === "superadmin" ? ["user", "admin", "superadmin"] : ["user"]

  function reset() {
    setUsername("")
    setPassword("")
    setRole("user")
  }

  async function submit() {
    if (!/^[a-zA-Z0-9_-]{3,30}$/.test(username)) {
      toast.error("用户名仅允许字母 / 数字 / _ / -，长度 3–30")
      return
    }
    if (password.length < 10) {
      toast.error("密码至少 10 位")
      return
    }
    setSubmitting(true)
    try {
      const r = await createAccount(username, password, role)
      if (!r.ok) {
        toast.error(r.message || "创建失败")
        return
      }
      toast.success(r.message || "账号已创建")
      reset()
      setOpen(false)
      await onCreated()
    } catch (err) {
      toast.error((err as Error).message)
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <AlertDialog open={open} onOpenChange={(v) => { if (!v) reset(); setOpen(v) }}>
      <Button
        variant="default"
        size="sm"
        onClick={() => setOpen(true)}
      >
        <Plus className="size-3.5" />
        新建账号
      </Button>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>新建账号</AlertDialogTitle>
          <AlertDialogDescription>
            创建后用户即可用所设密码登录。
          </AlertDialogDescription>
        </AlertDialogHeader>
        <div className="space-y-3">
          <div className="space-y-1.5">
            <Label htmlFor="ca-username">用户名</Label>
            <Input
              id="ca-username"
              value={username}
              onChange={(e) => setUsername(e.target.value)}
              placeholder="字母 / 数字 / _ / -，3–30"
              disabled={submitting}
            />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="ca-password">初始密码</Label>
            <Input
              id="ca-password"
              type="password"
              autoComplete="new-password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              placeholder="至少 10 位 / 含两类字符"
              disabled={submitting}
            />
          </div>
          <div className="space-y-1.5">
            <Label>角色</Label>
            <Select
              value={role}
              onValueChange={(v) => setRole(v as "admin" | "user" | "superadmin")}
            >
              <SelectTrigger size="sm">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {allowedRoles.includes("user") && (
                  <SelectItem value="user">普通用户</SelectItem>
                )}
                {allowedRoles.includes("admin") && (
                  <SelectItem value="admin">管理员</SelectItem>
                )}
                {allowedRoles.includes("superadmin") && (
                  <SelectItem value="superadmin">超级管理员</SelectItem>
                )}
              </SelectContent>
            </Select>
            {me.role === "admin" && (
              <p className="text-muted-foreground text-[11px]">
                普通管理员只能创建普通用户。如需创建管理员请联系超级管理员。
              </p>
            )}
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
            创建
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  )
}

function ResetPasswordDialog({
  account,
  open,
  onOpenChange,
  onSuccess,
}: {
  account: AccountDto
  open: boolean
  onOpenChange: (v: boolean) => void
  onSuccess: () => Promise<void>
}) {
  const [newPw, setNewPw] = useState("")
  const [confirmPw, setConfirmPw] = useState("")
  const [submitting, setSubmitting] = useState(false)

  function reset() {
    setNewPw("")
    setConfirmPw("")
  }

  async function submit() {
    if (newPw.length < 10) {
      toast.error("新密码至少 10 位")
      return
    }
    if (newPw !== confirmPw) {
      toast.error("两次密码不一致")
      return
    }
    setSubmitting(true)
    try {
      const r = await resetAccountPassword(account.id, newPw)
      if (!r.ok) {
        toast.error(r.message || "重置失败")
        return
      }
      toast.success(r.message || "密码已重置")
      reset()
      onOpenChange(false)
      await onSuccess()
    } catch (err) {
      toast.error((err as Error).message)
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <AlertDialog open={open} onOpenChange={(v) => { if (!v) reset(); onOpenChange(v) }}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>
            重置「{account.username}」的密码
          </AlertDialogTitle>
          <AlertDialogDescription>
            重置后该账号的所有 session 都会被吊销，对方需要用新密码重新登录。
          </AlertDialogDescription>
        </AlertDialogHeader>
        <div className="space-y-3">
          <div className="space-y-1.5">
            <Label htmlFor="rp-new">新密码（至少 10 位 / 含两类字符）</Label>
            <Input
              id="rp-new"
              type="password"
              autoComplete="new-password"
              value={newPw}
              onChange={(e) => setNewPw(e.target.value)}
              disabled={submitting}
            />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="rp-confirm">确认新密码</Label>
            <Input
              id="rp-confirm"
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
            重置
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  )
}

