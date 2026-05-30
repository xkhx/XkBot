import { useCallback, useEffect, useMemo, useState } from "react"
import { useNavigate } from "react-router"
import {
  AlertCircle,
  Loader2,
  LogOut,
  Monitor,
  Trash2,
  User,
} from "lucide-react"

import { Card, CardContent, CardHeader, CardTitle } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Button } from "~/components/ui/button"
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
import { CopyableText } from "~/components/copyable-text"
import { ErrorPanel } from "~/components/error-panel"
import { toast } from "~/components/toast"
import {
  fetchMe,
  fetchMySessions,
  revokeSession,
  UnauthorizedError,
  type MeDto,
  type SessionDto,
} from "~/lib/api"
import { clearToken } from "~/lib/auth"
import { formatAbsolute, formatRelative } from "~/lib/format"

export function meta() {
  return [{ title: "我的账号 — XkBot" }]
}

export default function MyAccountPage() {
  const navigate = useNavigate()
  const [me, setMe] = useState<MeDto | null>(null)
  const [sessions, setSessions] = useState<SessionDto[] | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [revokingAll, setRevokingAll] = useState(false)

  // 守卫：未登录跳回 /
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

  const refresh = useCallback(async () => {
    setLoading(true)
    try {
      const list = await fetchMySessions()
      setSessions(list)
      setError(null)
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        clearToken()
        navigate("/", { replace: true })
        return
      }
      setError((err as Error).message)
    } finally {
      setLoading(false)
    }
  }, [navigate])

  useEffect(() => {
    if (me) refresh()
  }, [me, refresh])

  async function handleRevoke(id: number) {
    try {
      const r = await revokeSession(id)
      if (r.ok) {
        toast.success("已吊销")
        refresh()
      } else {
        toast.error(r.message || "吊销失败")
      }
    } catch (err) {
      toast.error((err as Error).message)
    }
  }

  // 一键吊销其它所有设备：循环调用 revoke，最后刷新一次列表。
  // 账号被盗 / 长时间没用的设备清理场景刚需。
  async function handleRevokeOthers() {
    if (!sessions) return
    const others = sessions.filter((s) => !s.isCurrent)
    if (others.length === 0) return
    setRevokingAll(true)
    let okCount = 0
    let failCount = 0
    for (const s of others) {
      try {
        const r = await revokeSession(s.id)
        if (r.ok) okCount++
        else failCount++
      } catch {
        failCount++
      }
    }
    setRevokingAll(false)
    if (failCount === 0) {
      toast.success(`已吊销 ${okCount} 台设备`)
    } else {
      toast.error(`吊销 ${okCount} 台成功，${failCount} 台失败`)
    }
    refresh()
  }

  const otherCount = useMemo(
    () => (sessions ?? []).filter((s) => !s.isCurrent).length,
    [sessions],
  )

  if (!me) {
    return (
      <div className="mx-auto flex max-w-3xl flex-col gap-6 p-8">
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
    <div className="mx-auto flex max-w-3xl flex-col gap-6 p-8">
      <header>
        <h1 className="text-foreground flex items-center gap-2 text-2xl font-semibold tracking-tight">
          <User className="size-5" /> 我的账号
        </h1>
        <p className="text-muted-foreground mt-1 text-sm">
          {me.username} ·{" "}
          {me.role === "superadmin"
            ? "超级管理员"
            : me.role === "admin"
              ? "管理员"
              : "普通用户"}
        </p>
      </header>

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center justify-between gap-2 text-sm font-medium">
            <span className="flex items-center gap-2">
              <Monitor className="size-4" /> 活跃设备 ({sessions?.length ?? "—"})
            </span>
            <div className="flex items-center gap-2">
              {otherCount > 0 ? (
                <AlertDialog>
                  <AlertDialogTrigger asChild>
                    <Button
                      variant="outline"
                      size="sm"
                      disabled={revokingAll}
                      className="text-destructive"
                    >
                      {revokingAll ? (
                        <Loader2 className="size-3.5 animate-spin" />
                      ) : (
                        <LogOut className="size-3.5" />
                      )}
                      吊销其它设备 ({otherCount})
                    </Button>
                  </AlertDialogTrigger>
                  <AlertDialogContent>
                    <AlertDialogHeader>
                      <AlertDialogTitle>
                        吊销其它 {otherCount} 台设备？
                      </AlertDialogTitle>
                      <AlertDialogDescription>
                        当前设备保留登录状态。其它设备需要重新输入用户名密码。
                        若怀疑账号被盗，建议同时修改密码。
                      </AlertDialogDescription>
                    </AlertDialogHeader>
                    <AlertDialogFooter>
                      <AlertDialogCancel>取消</AlertDialogCancel>
                      <AlertDialogAction
                        variant="destructive"
                        onClick={handleRevokeOthers}
                      >
                        全部吊销
                      </AlertDialogAction>
                    </AlertDialogFooter>
                  </AlertDialogContent>
                </AlertDialog>
              ) : null}
              <Button
                variant="outline"
                size="sm"
                onClick={refresh}
                disabled={loading}
              >
                {loading ? <Loader2 className="size-3.5 animate-spin" /> : "刷新"}
              </Button>
            </div>
          </CardTitle>
        </CardHeader>
        <Separator />
        <CardContent className="p-0">
          {error && sessions === null ? (
            <ErrorPanel message={error} onRetry={refresh} retrying={loading} />
          ) : sessions === null ? (
            <div className="flex items-center justify-center gap-2 py-12">
              <Loader2 className="size-4 animate-spin" />
              <span className="text-muted-foreground text-sm">加载中…</span>
            </div>
          ) : sessions.length === 0 ? (
            <div className="flex flex-col items-center gap-2 py-12">
              <AlertCircle className="text-muted-foreground size-5" />
              <span className="text-muted-foreground text-sm">暂无活跃设备</span>
            </div>
          ) : (
            <ul className="divide-border divide-y">
              {sessions.map((s) => (
                <SessionRow key={s.id} session={s} onRevoke={handleRevoke} />
              ))}
            </ul>
          )}
        </CardContent>
      </Card>
      <p className="text-muted-foreground text-xs">
        Session 在 30 天无活动后自动过期。如发现陌生设备请立即吊销，并修改密码。
      </p>
    </div>
  )
}

function SessionRow({
  session,
  onRevoke,
}: {
  session: SessionDto
  onRevoke: (id: number) => void
}) {
  return (
    <li className="grid grid-cols-[1fr_auto] items-center gap-4 px-4 py-3">
      <div className="flex min-w-0 flex-col gap-1">
        <div className="flex flex-wrap items-center gap-2">
          {session.isCurrent ? (
            <Badge className="bg-emerald-500/10 text-emerald-700 dark:text-emerald-300">
              当前设备
            </Badge>
          ) : null}
          {session.remoteAddr ? (
            <CopyableText
              value={session.remoteAddr}
              className="text-foreground font-mono text-xs"
            />
          ) : (
            <span className="text-muted-foreground text-xs">—</span>
          )}
        </div>
        <div
          className="text-muted-foreground truncate text-xs"
          title={session.userAgent ?? ""}
        >
          {session.userAgent ?? "未知 User-Agent"}
        </div>
        <div className="text-muted-foreground/80 flex flex-wrap gap-3 text-[11px]">
          <span title={formatAbsolute(session.createdAt)}>
            登录于 {formatRelative(session.createdAt)}
          </span>
          <span title={formatAbsolute(session.lastUsedAt)}>
            最后活跃 {formatRelative(session.lastUsedAt)}
          </span>
        </div>
      </div>
      <div>
        {session.isCurrent ? (
          <Button variant="ghost" size="sm" disabled>
            当前设备
          </Button>
        ) : (
          <AlertDialog>
            <AlertDialogTrigger asChild>
              <Button variant="ghost" size="sm" className="text-destructive">
                <Trash2 className="size-3.5" />
                吊销
              </Button>
            </AlertDialogTrigger>
            <AlertDialogContent>
              <AlertDialogHeader>
                <AlertDialogTitle>吊销这台设备的 session？</AlertDialogTitle>
                <AlertDialogDescription>
                  对方需要重新输入用户名密码才能登录。
                </AlertDialogDescription>
              </AlertDialogHeader>
              <AlertDialogFooter>
                <AlertDialogCancel>取消</AlertDialogCancel>
                <AlertDialogAction onClick={() => onRevoke(session.id)}>
                  吊销
                </AlertDialogAction>
              </AlertDialogFooter>
            </AlertDialogContent>
          </AlertDialog>
        )}
      </div>
    </li>
  )
}
