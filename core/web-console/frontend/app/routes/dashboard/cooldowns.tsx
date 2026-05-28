import { useEffect, useRef, useState } from "react"
import { useNavigate } from "react-router"
import { Loader2, Timer } from "lucide-react"

import { Card, CardContent, CardHeader, CardTitle } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Separator } from "~/components/ui/separator"
import { cn } from "~/lib/utils"
import {
  fetchCooldowns,
  UnauthorizedError,
  type CooldownRuleDto,
} from "~/lib/api"

export function meta() {
  return [{ title: "冷却 — XkBot" }]
}

interface RuleSnapshot {
  rules: CooldownRuleDto[]
  fetchedAt: number
}

export default function CooldownsPage() {
  const navigate = useNavigate()
  const [snap, setSnap] = useState<RuleSnapshot | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [now, setNow] = useState(() => Date.now())
  const tickRef = useRef<ReturnType<typeof setInterval> | null>(null)

  // 5 秒拉一次
  useEffect(() => {
    let cancelled = false
    async function load() {
      try {
        const list = await fetchCooldowns()
        if (cancelled) return
        setSnap({ rules: list, fetchedAt: Date.now() })
        setError(null)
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
  }, [navigate])

  // 1 秒本地 tick 让倒计时实时减小
  useEffect(() => {
    tickRef.current = setInterval(() => setNow(Date.now()), 1000)
    return () => {
      if (tickRef.current) clearInterval(tickRef.current)
    }
  }, [])

  const totalActive = snap?.rules.reduce((sum, r) => sum + r.activeEntries.length, 0) ?? 0

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header>
        <h1 className="text-foreground flex items-center gap-2 text-2xl font-semibold tracking-tight">
          <Timer className="size-5" /> 冷却状态
        </h1>
        <p className="text-muted-foreground mt-1 text-sm">
          {snap
            ? `当前 ${snap.rules.length} 条规则、${totalActive} 个活跃桶`
            : error
              ? "加载失败"
              : "加载中…"}
        </p>
      </header>

      {snap === null ? (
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
      ) : snap.rules.length === 0 ? (
        <Card>
          <CardContent className="flex flex-col items-center gap-2 py-16">
            <div className="bg-muted flex size-12 items-center justify-center rounded-full">
              <Timer className="text-muted-foreground size-5" />
            </div>
            <p className="text-foreground text-sm font-medium">暂无活跃冷却桶</p>
            <p className="text-muted-foreground text-xs">
              触发命令后被冷却拦下时这里会出现条目
            </p>
          </CardContent>
        </Card>
      ) : (
        <div className="grid gap-3">
          {snap.rules.map((rule) => (
            <RuleCard
              key={rule.name}
              rule={rule}
              now={now}
              fetchedAt={snap.fetchedAt}
            />
          ))}
        </div>
      )}
    </div>
  )
}

function RuleCard({
  rule,
  now,
  fetchedAt,
}: {
  rule: CooldownRuleDto
  now: number
  fetchedAt: number
}) {
  const isAnonymous = rule.name.startsWith("anon-")
  return (
    <Card>
      <CardHeader className="flex flex-row items-center justify-between space-y-0 pb-3">
        <div className="flex items-center gap-2">
          <CardTitle className="font-mono text-sm font-medium">{rule.name}</CardTitle>
          {isAnonymous && (
            <Badge variant="outline" className="text-[10px]">
              匿名
            </Badge>
          )}
        </div>
        <Badge variant="secondary" className="font-mono text-[10px]">
          {rule.activeEntries.length} 个桶
        </Badge>
      </CardHeader>
      <Separator />
      <CardContent className="p-0">
        <ul>
          {rule.activeEntries.map((entry, i) => {
            // 后端给的 remainMillis 是 fetchedAt 时刻的剩余值；
            // 本地 tick 让倒计时按秒减小，避免每条都等下一次拉取
            const live = entry.remainMillis - (now - fetchedAt)
            return (
              <li
                key={entry.keyEncoded + i}
                className={cn(
                  "flex items-center justify-between gap-3 px-5 py-2.5",
                  i > 0 && "border-border border-t",
                )}
              >
                <span className="font-mono text-sm" title={entry.keyEncoded}>
                  {entry.keyEncoded}
                </span>
                <RemainBadge millis={live} />
              </li>
            )
          })}
        </ul>
      </CardContent>
    </Card>
  )
}

function RemainBadge({ millis }: { millis: number }) {
  // 后端拉到的是 fetchedAt 时刻的快照，本地 tick 减下来可能已经 <= 0 但条目还没刷新
  if (millis <= 0) {
    return (
      <span className="text-muted-foreground font-mono text-xs tabular-nums">
        即将释放
      </span>
    )
  }
  const text =
    millis < 1000
      ? `${millis} ms`
      : millis < 60_000
        ? `${(millis / 1000).toFixed(1)} 秒`
        : millis < 3_600_000
          ? `${(millis / 60_000).toFixed(1)} 分钟`
          : `${(millis / 3_600_000).toFixed(2)} 小时`
  const color =
    millis < 5_000
      ? "text-amber-600 dark:text-amber-500"
      : "text-foreground/90"
  return (
    <span className={cn("font-mono text-xs tabular-nums", color)}>{text}</span>
  )
}
