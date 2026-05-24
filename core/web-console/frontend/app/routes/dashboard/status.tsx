import { useEffect, useState } from "react"
import { useOutletContext, useNavigate } from "react-router"
import { Bot, Gauge, Layers, Server, Terminal, Timer } from "lucide-react"

import { Card, CardContent, CardHeader, CardTitle } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Separator } from "~/components/ui/separator"
import { formatUptime } from "~/lib/format"
import {
  fetchCommandStats,
  UnauthorizedError,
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
            <CardTitle className="text-sm font-medium">Bot 实例</CardTitle>
          </div>
          <Badge variant="secondary" className="font-mono text-[10px]">
            {status?.bots.length ?? 0}
          </Badge>
        </CardHeader>
        <Separator />
        <CardContent className="p-0">
          {!status || status.bots.length === 0 ? (
            <div className="text-muted-foreground flex flex-col items-center gap-2 px-4 py-12 text-sm">
              <span className="bg-muted size-8 rounded-full" />
              <span>暂无 Bot 连接</span>
            </div>
          ) : (
            <ul>
              {status.bots.map((bot, i) => (
                <li
                  key={bot.id}
                  className={
                    i > 0
                      ? "border-border flex items-center justify-between border-t px-5 py-3.5"
                      : "flex items-center justify-between px-5 py-3.5"
                  }
                >
                  <div className="flex items-center gap-3">
                    <div className="size-2 rounded-full bg-emerald-500 shadow-[0_0_4px] shadow-emerald-500/60" />
                    <div className="flex flex-col">
                      <span className="font-mono text-sm tabular-nums">
                        {bot.id}
                      </span>
                      <span className="text-muted-foreground text-xs">
                        {bot.platform}
                      </span>
                    </div>
                  </div>
                  <Badge variant="outline" className="text-[10px]">
                    在线
                  </Badge>
                </li>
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
