import { useEffect, useMemo, useState } from "react"
import { useNavigate } from "react-router"
import {
  CheckCircle2,
  History,
  Loader2,
  Search,
  XCircle,
} from "lucide-react"

import { Card, CardContent } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Input } from "~/components/ui/input"
import { cn } from "~/lib/utils"
import {
  fetchAudit,
  UnauthorizedError,
  type AuditEntry,
} from "~/lib/api"

export function meta() {
  return [{ title: "审计 — XkBot" }]
}

const TYPE_FILTERS: Array<{ label: string; value: string }> = [
  { label: "全部", value: "" },
  { label: "插件", value: "plugin." },
  { label: "命令", value: "command." },
  { label: "Bot", value: "bot." },
  { label: "账号", value: "account." },
  { label: "权限", value: "permission." },
  { label: "冷却", value: "cooldown." },
  { label: "IP 白名单", value: "web.ip." },
  { label: "鉴权", value: "auth." },
  { label: "系统", value: "framework." },
]

export default function AuditPage() {
  const navigate = useNavigate()
  const [entries, setEntries] = useState<AuditEntry[] | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [typeFilter, setTypeFilter] = useState("")
  const [query, setQuery] = useState("")

  // 筛选条件变化时立即重拉；非筛选场景 5 秒一次
  useEffect(() => {
    let cancelled = false
    async function load() {
      try {
        const list = await fetchAudit({ limit: 500, type: typeFilter, q: query })
        if (!cancelled) {
          setEntries(list)
          setError(null)
        }
      } catch (err) {
        if (cancelled) return
        if (err instanceof UnauthorizedError) {
          navigate("/", { replace: true })
          return
        }
        setError((err as Error).message)
      }
    }
    load()
    const id = setInterval(load, 5000)
    return () => {
      cancelled = true
      clearInterval(id)
    }
  }, [navigate, typeFilter, query])

  const successCount = useMemo(
    () => entries?.filter((e) => e.ok).length ?? 0,
    [entries],
  )
  const failedCount = useMemo(
    () => entries?.filter((e) => !e.ok).length ?? 0,
    [entries],
  )

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header>
        <h1 className="text-foreground flex items-center gap-2 text-2xl font-semibold tracking-tight">
          <History className="size-5" /> 操作审计
        </h1>
        <p className="text-muted-foreground mt-1 text-sm">
          {entries
            ? `共 ${entries.length} 条（成功 ${successCount} / 失败 ${failedCount}），最近 5 秒一次刷新`
            : error
              ? "加载失败"
              : "加载中…"}
        </p>
      </header>

      <Card>
        <CardContent className="flex flex-col gap-3 p-4">
          {/* 类型筛选 chip */}
          <div className="flex flex-wrap gap-1.5">
            {TYPE_FILTERS.map((f) => (
              <button
                key={f.value}
                type="button"
                onClick={() => setTypeFilter(f.value)}
                className={cn(
                  "rounded-md border px-2 py-1 text-xs transition-colors",
                  typeFilter === f.value
                    ? "border-primary bg-primary/10 text-primary"
                    : "border-border text-muted-foreground hover:bg-muted",
                )}
              >
                {f.label}
              </button>
            ))}
          </div>
          {/* 搜索框 */}
          <div className="flex items-center gap-2">
            <Search className="text-muted-foreground size-4" />
            <Input
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="搜索 target / 错误信息..."
              className="h-8"
            />
          </div>
        </CardContent>
      </Card>

      {entries === null ? (
        <Card>
          <CardContent className="flex items-center justify-center gap-2 py-16">
            {error ? (
              <span className="text-destructive text-sm">{error}</span>
            ) : (
              <>
                <Loader2 className="size-4 animate-spin" />
                <span className="text-muted-foreground text-sm">加载中…</span>
              </>
            )}
          </CardContent>
        </Card>
      ) : entries.length === 0 ? (
        <Card>
          <CardContent className="flex flex-col items-center gap-2 py-16">
            <div className="bg-muted flex size-12 items-center justify-center rounded-full">
              <History className="text-muted-foreground size-5" />
            </div>
            <p className="text-foreground text-sm font-medium">暂无审计记录</p>
            <p className="text-muted-foreground text-xs">
              在 Web 控制台执行写操作后这里会出现条目
            </p>
          </CardContent>
        </Card>
      ) : (
        <Card>
          <CardContent className="p-0">
            <ul className="divide-border divide-y">
              {entries.map((entry) => (
                <Row key={entry.id} entry={entry} />
              ))}
            </ul>
          </CardContent>
        </Card>
      )}
    </div>
  )
}

function Row({ entry }: { entry: AuditEntry }) {
  return (
    <li className="grid grid-cols-[auto_auto_1fr_auto] items-center gap-3 px-4 py-2.5 text-xs">
      {/* 状态图标 */}
      {entry.ok ? (
        <CheckCircle2 className="size-3.5 shrink-0 text-emerald-600 dark:text-emerald-400" />
      ) : (
        <XCircle className="text-destructive size-3.5 shrink-0" />
      )}
      {/* 类型 + source badge */}
      <div className="flex shrink-0 items-center gap-1.5">
        <Badge variant="secondary" className="font-mono text-[10px]">
          {entry.type}
        </Badge>
        <span className="text-muted-foreground/70 text-[10px]">{entry.source}</span>
      </div>
      {/* target + message */}
      <div className="flex min-w-0 flex-col">
        <span className="text-foreground truncate font-mono" title={entry.target}>
          {entry.target}
        </span>
        {entry.message && (
          <span
            className={cn(
              "truncate text-[11px]",
              entry.ok ? "text-muted-foreground" : "text-destructive",
            )}
            title={entry.message}
          >
            {entry.message}
          </span>
        )}
      </div>
      {/* 时间戳 */}
      <span className="text-muted-foreground/70 shrink-0 font-mono text-[10px] tabular-nums">
        {formatTime(entry.timeMs)}
      </span>
    </li>
  )
}

function formatTime(ms: number): string {
  const d = new Date(ms)
  const pad = (n: number) => n.toString().padStart(2, "0")
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}
