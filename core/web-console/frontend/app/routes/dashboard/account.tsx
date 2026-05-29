import { useCallback, useEffect, useState } from "react"
import { useNavigate } from "react-router"
import {
  AlertCircle,
  Loader2,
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
import { formatUptime } from "~/lib/format"

export function meta() {
  return [{ title: "我的账号 — XkBot" }]
}

export default function MyAccountPage() {
  const navigate = useNavigate()
  const [me, setMe] = useState<MeDto | null>(null)
  const [sessions, setSessions] = useState<SessionDto[] | null>(null)
  const [loading, setLoading] = useState(false)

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
          {me.username} · {me.role === "admin" ? "管理员" : "普通用户"}
        </p>
      </header>

      <Card>
        <CardHeader>
          <CardTitle className="flex items-center justify-between text-sm font-medium">
            <span className="flex items-center gap-2">
              <Monitor className="size-4" /> 活跃设备 ({sessions?.length ?? "—"})
            </span>
            <Button
              variant="outline"
              size="sm"
              onClick={refresh}
              disabled={loading}
            >
              {loading ? <Loader2 className="size-3.5 animate-spin" /> : "刷新"}
            </Button>
          </CardTitle>
        </CardHeader>
        <Separator />
        <CardContent className="p-0">
          {sessions === null ? (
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
  const now = Date.now()
  return (
    <li className="grid grid-cols-[1fr_auto] items-center gap-4 px-4 py-3">
      <div className="flex min-w-0 flex-col gap-1">
        <div className="flex flex-wrap items-center gap-2">
          {session.isCurrent ? (
            <Badge className="bg-emerald-500/10 text-emerald-700 dark:text-emerald-300">
              当前设备
            </Badge>
          ) : null}
          <span className="text-foreground font-mono text-xs">
            {session.remoteAddr ?? "—"}
          </span>
        </div>
        <div className="text-muted-foreground truncate text-xs" title={session.userAgent ?? ""}>
          {session.userAgent ?? "未知 User-Agent"}
        </div>
        <div className="text-muted-foreground/80 flex flex-wrap gap-3 text-[11px]">
          <span>登录于 {formatLocal(session.createdAt)}</span>
          <span>最后活跃 {formatUptime(now - session.lastUsedAt)}前</span>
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

function formatLocal(ms: number): string {
  const d = new Date(ms)
  const pad = (n: number) => n.toString().padStart(2, "0")
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
}
