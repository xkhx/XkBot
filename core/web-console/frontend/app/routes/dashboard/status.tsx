import { useEffect, useRef, useState } from "react"
import { useOutletContext, useNavigate } from "react-router"
import {
  Bot,
  Gauge,
  Layers,
  Loader2,
  RotateCw,
  Server,
  Terminal,
  Timer,
} from "lucide-react"

import { Card, CardContent, CardHeader, CardTitle } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Button } from "~/components/ui/button"
import { Separator } from "~/components/ui/separator"
import { cn } from "~/lib/utils"
import { formatUptime } from "~/lib/format"
import {
  fetchBots,
  fetchCommandStats,
  reconnectBot,
  UnauthorizedError,
  type BotInfo,
  type CommandStatsDto,
  type StatusDto,
} from "~/lib/api"

export function meta() {
  return [{ title: "状态 — XkBot" }]
}

interface OutletCtx {
  status: StatusDto | null
  statusError: boolean
}

export default function StatusPage() {
  const { status, statusError } = useOutletContext<OutletCtx>()
  const navigate = useNavigate()

  // 本地秒级 ticker，让运行时间不显得卡顿
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), 1000)
    return () => clearInterval(id)
  }, [])

  // 用 status 上报时刻 + 本地 tick 计算实时 uptime
  const [baseTimestamp, setBaseTimestamp] = useState(() => Date.now())
  const [baseUptime, setBaseUptime] = useState(0)
  useEffect(() => {
    if (status) {
      setBaseTimestamp(Date.now())
      setBaseUptime(status.uptimeMs)
    }
  }, [status?.uptimeMs])

  const liveUptime = baseUptime + (now - baseTimestamp)

  // 命令统计 5 秒一拉
  const [stats, setStats] = useState<CommandStatsDto | null>(null)
  useEffect(() => {
    let cancelled = false
    async function load() {
      try {
        const s = await fetchCommandStats()
        if (!cancelled) setStats(s)
      } catch (err) {
        if (cancelled) return
        if (err instanceof UnauthorizedError) {
          navigate("/", { replace: true })
        }
      }
    }
    load()
    const id = setInterval(load, 5000)
    return () => {
      cancelled = true
      clearInterval(id)
    }
  }, [navigate])

  // Bot 连接详情（含 sessionLabel / 心跳）3 秒一拉，单独通道
  const [bots, setBots] = useState<BotInfo[] | null>(null)
  const [botsLastFetchedAt, setBotsLastFetchedAt] = useState<number>(() =>
    Date.now(),
  )
  const [reconnecting, setReconnecting] = useState<Record<string, boolean>>({})
  const [reconnectBanner, setReconnectBanner] = useState<{
    ok: boolean
    message: string
    token: number
  } | null>(null)
  const reconnectTokenRef = useRef(0)

  async function refreshBots() {
    try {
      const list = await fetchBots()
      setBots(list)
      setBotsLastFetchedAt(Date.now())
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
      }
    }
  }

  useEffect(() => {
    let cancelled = false
    async function tick() {
      if (cancelled) return
      await refreshBots()
    }
    tick()
    const id = setInterval(tick, 3000)
    return () => {
      cancelled = true
      clearInterval(id)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [navigate])

  useEffect(() => {
    if (!reconnectBanner) return
    const t = setTimeout(() => {
      setReconnectBanner((cur) =>
        cur && cur.token === reconnectBanner.token ? null : cur,
      )
    }, 5000)
    return () => clearTimeout(t)
  }, [reconnectBanner])

  async function handleReconnect(sessionLabel: string) {
    if (reconnecting[sessionLabel]) return
    setReconnecting((s) => ({ ...s, [sessionLabel]: true }))
    try {
      const result = await reconnectBot(sessionLabel)
      reconnectTokenRef.current += 1
      setReconnectBanner({
        ok: result.ok,
        message: result.message,
        token: reconnectTokenRef.current,
      })
      await refreshBots()
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      reconnectTokenRef.current += 1
      setReconnectBanner({
        ok: false,
        message: (err as Error).message,
        token: reconnectTokenRef.current,
      })
    } finally {
      setReconnecting((s) => {
        const { [sessionLabel]: _omit, ...rest } = s
        return rest
      })
    }
  }

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header className="flex items-baseline justify-between">
        <div>
          <h1 className="text-foreground text-2xl font-semibold tracking-tight">
            状态总览
          </h1>
          <p className="text-muted-foreground mt-1 text-sm">
            {statusError
              ? "无法连接到服务，正在重试…"
              : "实时显示框架运行状态"}
          </p>
        </div>
      </header>

      {reconnectBanner && (
        <div
          className={cn(
            "rounded-md border px-3 py-2 text-sm",
            reconnectBanner.ok
              ? "border-emerald-500/30 bg-emerald-500/10 text-emerald-700 dark:text-emerald-300"
              : "border-destructive/30 bg-destructive/10 text-destructive",
          )}
          role="status"
        >
          {reconnectBanner.message}
        </div>
      )}

      <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
        <MetricCard
          icon={<Server className="size-4" />}
          label="版本"
          value={status?.version ?? "—"}
          mono
        />
        <MetricCard
          icon={<Timer className="size-4" />}
          label="运行时间"
          value={status ? formatUptime(liveUptime) : "—"}
          mono
        />
        <MetricCard
          icon={<Layers className="size-4" />}
          label="已加载插件"
          value={status?.pluginsCount?.toString() ?? "—"}
          mono
        />
      </div>

      <Card>
        <CardHeader className="flex flex-row items-center justify-between space-y-0">
          <div className="flex items-center gap-2">
            <Bot className="text-muted-foreground size-4" />
            <CardTitle className="text-sm font-medium">Bot 连接</CardTitle>
          </div>
          <Badge variant="secondary" className="font-mono text-[10px]">
            {bots?.length ?? 0}
          </Badge>
        </CardHeader>
        <Separator />
        <CardContent className="p-0">
          {bots === null ? (
            <div className="text-muted-foreground flex items-center justify-center gap-2 py-12 text-sm">
              <Loader2 className="size-4 animate-spin" />
              <span>加载中…</span>
            </div>
          ) : bots.length === 0 ? (
            <div className="text-muted-foreground flex flex-col items-center gap-2 px-4 py-12 text-sm">
              <span className="bg-muted size-8 rounded-full" />
              <span>暂无 Bot 连接</span>
            </div>
          ) : (
            <ul>
              {bots.map((bot, i) => (
                <BotRow
                  key={bot.sessionLabel || `${bot.id}#${i}`}
                  bot={bot}
                  topBorder={i > 0}
                  // 心跳延迟以拉取时刻为基准 + 本地秒级 tick，避免一直显示固定值
                  liveAgo={
                    bot.lastHeartbeatAgoMs == null
                      ? null
                      : bot.lastHeartbeatAgoMs + (now - botsLastFetchedAt)
                  }
                  busy={!!reconnecting[bot.sessionLabel]}
                  onReconnect={() => handleReconnect(bot.sessionLabel)}
                />
              ))}
            </ul>
          )}
        </CardContent>
      </Card>

      {/* 命令统计 + 框架延迟 */}
      <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
        <Card className="md:col-span-2">
          <CardHeader className="flex flex-row items-center justify-between space-y-0">
            <div className="flex items-center gap-2">
              <Terminal className="text-muted-foreground size-4" />
              <CardTitle className="text-sm font-medium">命令统计</CardTitle>
            </div>
            <Badge variant="secondary" className="font-mono text-[10px]">
              共 {stats?.totalCount ?? 0} 次
            </Badge>
          </CardHeader>
          <Separator />
          <CardContent className="p-0">
            {!stats || stats.items.length === 0 ? (
              <div className="text-muted-foreground flex items-center justify-center py-8 text-sm">
                暂无记录
              </div>
            ) : (
              <ul>
                {stats.items.slice(0, 5).map((item, i) => (
                  <li
                    key={item.command}
                    className={
                      i > 0
                        ? "border-border flex items-center justify-between border-t px-5 py-2.5"
                        : "flex items-center justify-between px-5 py-2.5"
                    }
                  >
                    <span className="text-foreground/90 font-mono text-sm">
                      /{item.command}
                    </span>
                    <span className="text-muted-foreground font-mono text-xs tabular-nums">
                      {item.count}
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </CardContent>
        </Card>

        <Card>
          <CardHeader className="space-y-0">
            <div className="flex items-center gap-2">
              <Gauge className="text-muted-foreground size-4" />
              <CardTitle className="text-sm font-medium">派发延迟</CardTitle>
            </div>
          </CardHeader>
          <Separator />
          <CardContent className="space-y-2.5 px-5 py-4">
            {stats?.latency ? (
              <>
                <LatencyRow label="平均" value={stats.latency.avgMs} />
                <LatencyRow label="P95" value={stats.latency.p95Ms} />
                <LatencyRow label="峰值" value={stats.latency.maxMs} />
                <p className="text-muted-foreground/70 pt-1 text-[10px]">
                  最近 {stats.latency.sampleCount} 次采样
                </p>
              </>
            ) : (
              <p className="text-muted-foreground py-6 text-center text-sm">
                暂无数据
              </p>
            )}
          </CardContent>
        </Card>
      </div>
    </div>
  )
}

function BotRow({
  bot,
  topBorder,
  liveAgo,
  busy,
  onReconnect,
}: {
  bot: BotInfo
  topBorder: boolean
  liveAgo: number | null
  busy: boolean
  onReconnect: () => void
}) {
  const dotColor = bot.connected
    ? "bg-emerald-500 shadow-[0_0_4px] shadow-emerald-500/60"
    : "bg-muted-foreground"
  const heartbeatColor =
    liveAgo == null
      ? "text-muted-foreground"
      : liveAgo > 60_000
        ? "text-destructive"
        : liveAgo > 10_000
          ? "text-amber-600 dark:text-amber-500"
          : "text-muted-foreground"
  return (
    <li
      className={cn(
        "flex items-center justify-between gap-3 px-5 py-3.5",
        topBorder && "border-border border-t",
      )}
    >
      <div className="flex min-w-0 items-center gap-3">
        <div className={cn("size-2 shrink-0 rounded-full", dotColor)} />
        <div className="flex min-w-0 flex-col">
          <div className="flex items-baseline gap-2">
            <span className="font-mono text-sm tabular-nums">
              {bot.id !== 0 ? bot.id : "—"}
            </span>
            <Badge variant="outline" className="text-[10px]">
              {bot.connectionType === "forward"
                ? "正向"
                : bot.connectionType === "reverse"
                  ? "反向"
                  : bot.connectionType || "—"}
            </Badge>
            {bot.platform && (
              <span className="text-muted-foreground text-[10px]">
                {bot.platform}
              </span>
            )}
          </div>
          <span
            className="text-muted-foreground truncate font-mono text-[11px]"
            title={bot.sessionLabel}
          >
            {bot.sessionLabel || "—"}
          </span>
        </div>
      </div>
      <div className="flex shrink-0 items-center gap-3">
        <div className="flex flex-col items-end">
          <span className={cn("text-xs", heartbeatColor)}>
            {liveAgo == null
              ? "无心跳"
              : `${formatHeartbeat(liveAgo)} 前心跳`}
          </span>
          <span className="text-muted-foreground text-[10px]">
            {bot.connected ? "在线" : "离线"}
          </span>
        </div>
        <Button
          variant="outline"
          size="icon-sm"
          onClick={onReconnect}
          disabled={busy || !bot.canReconnect}
          title={
            bot.canReconnect ? "主动重连" : "反向 WS 不支持主动重连，由对端发起"
          }
          aria-label="重连"
        >
          {busy ? (
            <Loader2 className="size-3.5 animate-spin" />
          ) : (
            <RotateCw className="size-3.5" />
          )}
        </Button>
      </div>
    </li>
  )
}

function formatHeartbeat(ms: number): string {
  if (ms < 1000) return `${ms} ms`
  if (ms < 60_000) return `${(ms / 1000).toFixed(0)} 秒`
  if (ms < 3_600_000) return `${(ms / 60_000).toFixed(0)} 分钟`
  return `${(ms / 3_600_000).toFixed(1)} 小时`
}

function LatencyRow({ label, value }: { label: string; value: number }) {
  return (
    <div className="flex items-baseline justify-between">
      <span className="text-muted-foreground text-xs">{label}</span>
      <span className="text-foreground font-mono text-sm tabular-nums">
        {value.toFixed(1)}
        <span className="text-muted-foreground/70 ml-0.5 text-[10px]">ms</span>
      </span>
    </div>
  )
}

function MetricCard(props: {
  icon: React.ReactNode
  label: string
  value: string
  mono?: boolean
}) {
  return (
    <Card className="overflow-hidden">
      <CardContent className="p-5">
        <div className="text-muted-foreground flex items-center gap-2 text-xs">
          {props.icon}
          {props.label}
        </div>
        <div
          className={
            props.mono
              ? "text-foreground mt-3 font-mono text-2xl font-semibold tracking-tight tabular-nums"
              : "text-foreground mt-3 text-2xl font-semibold tracking-tight"
          }
        >
          {props.value}
        </div>
      </CardContent>
    </Card>
  )
}
