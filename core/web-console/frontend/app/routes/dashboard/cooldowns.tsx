import { useEffect, useMemo, useRef, useState } from "react"
import { useNavigate } from "react-router"
import { Loader2, Search, Timer, Trash2, X } from "lucide-react"

import { Card, CardContent, CardHeader, CardTitle } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Button } from "~/components/ui/button"
import { Input } from "~/components/ui/input"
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
import { ErrorPanel } from "~/components/error-panel"
import { cn } from "~/lib/utils"
import {
  fetchCooldowns,
  resetCooldownAll,
  resetCooldownEntry,
  resetCooldownRule,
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
  const [search, setSearch] = useState("")
  const tickRef = useRef<ReturnType<typeof setInterval> | null>(null)

  async function load() {
    try {
      const list = await fetchCooldowns()
      setSnap({ rules: list, fetchedAt: Date.now() })
      setError(null)
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      setError((err as Error).message)
    }
  }

  // 5 秒拉一次
  useEffect(() => {
    let cancelled = false
    async function tick() {
      if (cancelled) return
      await load()
    }
    tick()
    const id = setInterval(tick, 5000)
    return () => {
      cancelled = true
      clearInterval(id)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [navigate])

  // 1 秒本地 tick 让倒计时实时减小
  useEffect(() => {
    tickRef.current = setInterval(() => setNow(Date.now()), 1000)
    return () => {
      if (tickRef.current) clearInterval(tickRef.current)
    }
  }, [])

  const totalActive = snap?.rules.reduce((sum, r) => sum + r.activeEntries.length, 0) ?? 0

  /** 按规则名 / 桶 keyEncoded 大小写不敏感过滤。 */
  const visibleRules = useMemo(() => {
    if (!snap) return null
    const q = search.trim().toLowerCase()
    if (!q) return snap.rules
    return snap.rules.filter(
      (r) =>
        r.name.toLowerCase().includes(q) ||
        r.activeEntries.some((e) => e.keyEncoded.toLowerCase().includes(q)),
    )
  }, [snap, search])

  async function handleResetAll() {
    try {
      const r = await resetCooldownAll()
      if (r.ok) toast.success(r.message || "已清空全部冷却")
      else toast.error(r.message)
      await load()
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      toast.error((err as Error).message)
    }
  }

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header className="flex items-end justify-between gap-4">
        <div>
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
        </div>
        {snap && snap.rules.length > 0 && (
          <AlertDialog>
            <AlertDialogTrigger asChild>
              <Button variant="destructive" size="sm">
                <Trash2 className="size-3.5" />
                清空全部
              </Button>
            </AlertDialogTrigger>
            <AlertDialogContent>
              <AlertDialogHeader>
                <AlertDialogTitle>清空全部冷却？</AlertDialogTitle>
                <AlertDialogDescription>
                  会立即解除所有规则、所有用户/群的冷却限制。该操作不可撤销，
                  但不影响规则配置本身。
                </AlertDialogDescription>
              </AlertDialogHeader>
              <AlertDialogFooter>
                <AlertDialogCancel>取消</AlertDialogCancel>
                <AlertDialogAction onClick={handleResetAll}>
                  确认清空
                </AlertDialogAction>
              </AlertDialogFooter>
            </AlertDialogContent>
          </AlertDialog>
        )}
      </header>

      {snap === null ? (
        error ? (
          <ErrorPanel
            message={error}
            onRetry={() => {
              setError(null)
              load()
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
        <>
          <Card>
            <CardContent className="flex items-center gap-2 p-3">
              <Search className="text-muted-foreground size-4" />
              <Input
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="搜索规则名 / 桶 key..."
                className="h-7 flex-1"
              />
              {search && (
                <span className="text-muted-foreground text-xs">
                  {visibleRules?.length ?? 0} / {snap.rules.length}
                </span>
              )}
            </CardContent>
          </Card>
          {visibleRules && visibleRules.length === 0 ? (
            <Card>
              <CardContent className="text-muted-foreground py-12 text-center text-sm">
                无匹配规则
              </CardContent>
            </Card>
          ) : (
            <div className="grid gap-3">
              {(visibleRules ?? []).map((rule) => (
                <RuleCard
                  key={rule.name}
                  rule={rule}
                  now={now}
                  fetchedAt={snap.fetchedAt}
                  onChanged={load}
                />
              ))}
            </div>
          )}
        </>
      )}
    </div>
  )
}

function RuleCard({
  rule,
  now,
  fetchedAt,
  onChanged,
}: {
  rule: CooldownRuleDto
  now: number
  fetchedAt: number
  onChanged: () => Promise<void>
}) {
  const navigate = useNavigate()
  const isAnonymous = rule.name.startsWith("anon-")

  async function handleResetRule() {
    try {
      const r = await resetCooldownRule(rule.name)
      if (r.ok) toast.success(r.message || "已清空该规则")
      else toast.error(r.message)
      await onChanged()
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      toast.error((err as Error).message)
    }
  }

  async function handleResetEntry(keyEncoded: string) {
    try {
      const r = await resetCooldownEntry(rule.name, keyEncoded)
      if (r.ok) toast.success(r.message || "已重置")
      else toast.error(r.message)
      await onChanged()
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      toast.error((err as Error).message)
    }
  }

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
        <div className="flex items-center gap-2">
          <Badge variant="secondary" className="font-mono text-[10px]">
            {rule.activeEntries.length} 个桶
          </Badge>
          <AlertDialog>
            <AlertDialogTrigger asChild>
              <Button variant="ghost" size="xs" title="清空该规则全部桶">
                <Trash2 className="size-3 text-destructive" />
                清空规则
              </Button>
            </AlertDialogTrigger>
            <AlertDialogContent>
              <AlertDialogHeader>
                <AlertDialogTitle>
                  清空规则「{rule.name}」的全部冷却？
                </AlertDialogTitle>
                <AlertDialogDescription>
                  会解除该规则下所有用户/群的冷却，共 {rule.activeEntries.length} 个桶。
                </AlertDialogDescription>
              </AlertDialogHeader>
              <AlertDialogFooter>
                <AlertDialogCancel>取消</AlertDialogCancel>
                <AlertDialogAction onClick={handleResetRule}>
                  确认清空
                </AlertDialogAction>
              </AlertDialogFooter>
            </AlertDialogContent>
          </AlertDialog>
        </div>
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
                <div className="flex items-center gap-2">
                  <RemainBadge millis={live} />
                  <Button
                    variant="ghost"
                    size="icon-xs"
                    title="解除该桶冷却"
                    aria-label="解除该桶冷却"
                    onClick={() => handleResetEntry(entry.keyEncoded)}
                  >
                    <X className="size-3 text-destructive" />
                  </Button>
                </div>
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
