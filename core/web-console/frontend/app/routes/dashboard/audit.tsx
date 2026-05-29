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
import { Button } from "~/components/ui/button"
import { Input } from "~/components/ui/input"
import { CopyableText } from "~/components/copyable-text"
import { ErrorPanel } from "~/components/error-panel"
import { cn } from "~/lib/utils"
import { formatRelative, formatShortAbsolute } from "~/lib/format"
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

const PAGE_SIZE = 200

export default function AuditPage() {
  const navigate = useNavigate()
  const [source, setSource] = useState<"memory" | "persistent">("memory")
  const [entries, setEntries] = useState<AuditEntry[] | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [typeFilter, setTypeFilter] = useState("")
  const [query, setQuery] = useState("")
  const [reachedEnd, setReachedEnd] = useState(false)
  const [loadingMore, setLoadingMore] = useState(false)
  // 错误恢复用：让"重试"按钮触发 useEffect 重新跑一次
  const [reloadKey, setReloadKey] = useState(0)

  // 切换 source / 筛选时重置 + 清空，避免持久化模式累积无关数据
  useEffect(() => {
    setReachedEnd(false)
    setEntries(null)
  }, [source, typeFilter, query])

  // 实时模式（memory）5 秒轮询；持久化模式只在筛选 / 切 source 时拉一次
  useEffect(() => {
    let cancelled = false
    async function load() {
      try {
        const list = await fetchAudit({
          limit: PAGE_SIZE,
          type: typeFilter,
          q: query,
          source,
          offset: 0,
        })
        if (!cancelled) {
          setEntries(list)
          setError(null)
          setReachedEnd(list.length < PAGE_SIZE)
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
    if (source === "memory") {
      const id = setInterval(load, 5000)
      return () => {
        cancelled = true
        clearInterval(id)
      }
    }
    return () => {
      cancelled = true
    }
  }, [navigate, source, typeFilter, query, reloadKey])

  const successCount = useMemo(
    () => entries?.filter((e) => e.ok).length ?? 0,
    [entries],
  )
  const failedCount = useMemo(
    () => entries?.filter((e) => !e.ok).length ?? 0,
    [entries],
  )

  async function loadMore() {
    if (source !== "persistent" || reachedEnd || loadingMore || entries === null) return
    const nextOffset = entries.length
    setLoadingMore(true)
    try {
      const more = await fetchAudit({
        limit: PAGE_SIZE,
        type: typeFilter,
        q: query,
        source,
        offset: nextOffset,
      })
      setEntries([...entries, ...more])
      setReachedEnd(more.length < PAGE_SIZE)
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      setError((err as Error).message)
    } finally {
      setLoadingMore(false)
    }
  }

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header>
        <h1 className="text-foreground flex items-center gap-2 text-2xl font-semibold tracking-tight">
          <History className="size-5" /> 操作审计
        </h1>
        <p className="text-muted-foreground mt-1 text-sm">
          {entries
            ? `共 ${entries.length} 条（成功 ${successCount} / 失败 ${failedCount}）${source === "memory" ? "，最近 5 秒一次刷新" : "，持久化保留 30 天"}`
            : error
              ? "加载失败"
              : "加载中…"}
        </p>
      </header>

      <Card>
        <CardContent className="flex flex-col gap-3 p-4">
          {/* 数据源切换 */}
          <div className="flex gap-1 self-start rounded-md border p-1">
            <button
              type="button"
              onClick={() => setSource("memory")}
              className={cn(
                "rounded px-3 py-1 text-xs transition-colors",
                source === "memory"
                  ? "bg-primary text-primary-foreground"
                  : "text-muted-foreground hover:bg-muted",
              )}
            >
              实时（内存）
            </button>
            <button
              type="button"
              onClick={() => setSource("persistent")}
              className={cn(
                "rounded px-3 py-1 text-xs transition-colors",
                source === "persistent"
                  ? "bg-primary text-primary-foreground"
                  : "text-muted-foreground hover:bg-muted",
              )}
            >
              持久化（安全事件）
            </button>
          </div>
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
        error ? (
          <ErrorPanel
            message={error}
            onRetry={() => {
              setError(null)
              setReloadKey((k) => k + 1)
            }}
          />
        ) : (
          <Card>
            <CardContent className="flex items-center justify-center gap-2 py-16">
              <Loader2 className="size-4 animate-spin" />
              <span className="text-muted-foreground text-sm">加载中…</span>
            </CardContent>
          </Card>
        )
      ) : entries.length === 0 ? (
        <Card>
          <CardContent className="flex flex-col items-center gap-2 py-16">
            <div className="bg-muted flex size-12 items-center justify-center rounded-full">
              <History className="text-muted-foreground size-5" />
            </div>
            <p className="text-foreground text-sm font-medium">暂无审计记录</p>
            <p className="text-muted-foreground text-xs">
              {source === "memory"
                ? "在 Web 控制台执行写操作后这里会出现条目"
                : "持久化只记录安全事件（鉴权 / 账号 / 白名单等）"}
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
            {source === "persistent" && !reachedEnd ? (
              <div className="flex justify-center p-4">
                <Button
                  variant="outline"
                  size="sm"
                  onClick={loadMore}
                  disabled={loadingMore}
                >
                  {loadingMore ? <Loader2 className="size-3.5 animate-spin" /> : "加载更多"}
                </Button>
              </div>
            ) : null}
          </CardContent>
        </Card>
      )}
    </div>
  )
}

function Row({ entry }: { entry: AuditEntry }) {
  const navigate = useNavigate()
  // type 前缀 → 跳转目标。点击 badge 时跳到对应资源页，方便从审计快速钻取
  const jumpTarget = getJumpTarget(entry.type)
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
        {jumpTarget ? (
          <button
            type="button"
            onClick={() => navigate(jumpTarget)}
            title={`跳转到 ${jumpTarget}`}
            className="cursor-pointer"
          >
            <Badge
              variant="secondary"
              className="font-mono text-[10px] hover:bg-muted-foreground/20 transition-colors"
            >
              {entry.type}
            </Badge>
          </button>
        ) : (
          <Badge variant="secondary" className="font-mono text-[10px]">
            {entry.type}
          </Badge>
        )}
        <span className="text-muted-foreground/70 text-[10px]">{entry.source}</span>
      </div>
      {/* target + message */}
      <div className="flex min-w-0 flex-col">
        <CopyableText
          value={entry.target}
          className="text-foreground truncate font-mono"
        >
          <span className="truncate">{entry.target}</span>
        </CopyableText>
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
      {/* 时间戳：显示精确时间，hover 看相对 */}
      <span
        className="text-muted-foreground/70 shrink-0 font-mono text-[10px] tabular-nums"
        title={formatRelative(entry.timeMs)}
      >
        {formatShortAbsolute(entry.timeMs)}
      </span>
    </li>
  )
}

/**
 * 根据审计 type 前缀返回点击 badge 时的跳转目标。返回 null 表示该类型无对应页面，
 * badge 渲染为不可点击的纯展示。
 *
 * 跳转规则：
 * - plugin.* → /plugins
 * - account.* → /accounts（admin 才能看到，普通 user 跳过去会被路由守卫弹回，可接受）
 * - permission.* → /permissions
 * - cooldown.* → /cooldowns
 * - bot.* → /groups（bot 相关多是发消息 / 重连，跳群列表最合适）
 * - web.ip.* / auth.* → /dashboard/account（自助页能看 IP 白名单 / session 状态）
 * - framework.* / 其它 → null（无清晰落点）
 */
function getJumpTarget(type: string): string | null {
  if (type.startsWith("plugin.")) return "/dashboard/plugins"
  if (type.startsWith("account.")) return "/dashboard/accounts"
  if (type.startsWith("permission.")) return "/dashboard/permissions"
  if (type.startsWith("cooldown.")) return "/dashboard/cooldowns"
  if (type.startsWith("bot.")) return "/dashboard/groups"
  if (type.startsWith("web.ip.")) return "/dashboard/config"
  return null
}

