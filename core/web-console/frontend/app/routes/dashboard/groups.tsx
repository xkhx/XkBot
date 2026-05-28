import { useEffect, useState } from "react"
import { useNavigate } from "react-router"
import { Loader2, RefreshCw, Users } from "lucide-react"

import { Card, CardContent } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Button } from "~/components/ui/button"
import {
  fetchGroupBots,
  fetchGroups,
  UnauthorizedError,
  type GroupListResult,
} from "~/lib/api"

export function meta() {
  return [{ title: "群列表 — XkBot" }]
}

const SELECTED_BOT_KEY = "xkbot.console.selectedBotId"

export default function GroupsPage() {
  const navigate = useNavigate()
  const [bots, setBots] = useState<number[] | null>(null)
  const [selectedBot, setSelectedBot] = useState<number | null>(null)
  const [result, setResult] = useState<GroupListResult | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)

  // 拉 bot 列表
  useEffect(() => {
    let cancelled = false
    async function loadBots() {
      try {
        const list = await fetchGroupBots()
        if (cancelled) return
        setBots(list)
        // 优先恢复 localStorage；否则取第一个
        if (list.length === 0) {
          setSelectedBot(null)
          return
        }
        const stored = Number(localStorage.getItem(SELECTED_BOT_KEY))
        const initial =
          stored && list.includes(stored) ? stored : list[0]
        setSelectedBot(initial)
      } catch (err) {
        if (cancelled) return
        if (err instanceof UnauthorizedError) {
          navigate("/", { replace: true })
          return
        }
        setError((err as Error).message)
      }
    }
    loadBots()
    const id = setInterval(loadBots, 30_000)
    return () => {
      cancelled = true
      clearInterval(id)
    }
  }, [navigate])

  // selectedBot 变化时拉群列表
  useEffect(() => {
    if (selectedBot == null) {
      setResult(null)
      return
    }
    localStorage.setItem(SELECTED_BOT_KEY, String(selectedBot))
    let cancelled = false
    async function loadGroups(botId: number) {
      setLoading(true)
      try {
        const r = await fetchGroups(botId)
        if (!cancelled) {
          setResult(r)
          setError(null)
        }
      } catch (err) {
        if (cancelled) return
        if (err instanceof UnauthorizedError) {
          navigate("/", { replace: true })
          return
        }
        setError((err as Error).message)
      } finally {
        if (!cancelled) setLoading(false)
      }
    }
    loadGroups(selectedBot)
    // 群列表不像状态那样高频更新，60 秒一次
    const id = setInterval(() => loadGroups(selectedBot), 60_000)
    return () => {
      cancelled = true
      clearInterval(id)
    }
  }, [selectedBot, navigate])

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header>
        <h1 className="text-foreground flex items-center gap-2 text-2xl font-semibold tracking-tight">
          <Users className="size-5" /> 群列表
        </h1>
        <p className="text-muted-foreground mt-1 text-sm">
          {result?.ok
            ? `Bot ${selectedBot} 加入 ${result.groups.length} 个群`
            : "选择 Bot 查询其加入的群"}
        </p>
      </header>

      <Card>
        <CardContent className="flex items-center gap-3 p-4">
          <span className="text-muted-foreground text-sm">Bot：</span>
          {bots === null ? (
            <Loader2 className="size-4 animate-spin" />
          ) : bots.length === 0 ? (
            <span className="text-muted-foreground text-sm">暂无在线 Bot</span>
          ) : (
            <select
              value={selectedBot ?? ""}
              onChange={(e) => setSelectedBot(Number(e.target.value))}
              className="border-input bg-background text-foreground focus-visible:border-ring focus-visible:ring-ring/50 h-8 rounded-lg border px-2 text-sm transition-colors outline-none focus-visible:ring-3 dark:bg-input/30"
            >
              {bots.map((id) => (
                <option key={id} value={id}>
                  {id}
                </option>
              ))}
            </select>
          )}
          <div className="flex-1" />
          <Button
            variant="outline"
            size="sm"
            onClick={() => selectedBot != null && setSelectedBot(selectedBot)}
            disabled={loading || selectedBot == null}
            title="刷新"
          >
            {loading ? (
              <Loader2 className="size-3.5 animate-spin" />
            ) : (
              <RefreshCw className="size-3.5" />
            )}
            刷新
          </Button>
        </CardContent>
      </Card>

      {error ? (
        <Card>
          <CardContent className="flex flex-col items-center gap-2 py-12">
            <p className="text-destructive text-sm">{error}</p>
          </CardContent>
        </Card>
      ) : result === null ? (
        bots != null && bots.length === 0 ? (
          <Card>
            <CardContent className="flex flex-col items-center gap-2 py-12">
              <p className="text-muted-foreground text-sm">
                暂无在线 Bot，无法查询群列表
              </p>
            </CardContent>
          </Card>
        ) : (
          <Card>
            <CardContent className="flex items-center justify-center gap-2 py-16">
              <Loader2 className="size-4 animate-spin" />
              <span className="text-muted-foreground text-sm">加载中…</span>
            </CardContent>
          </Card>
        )
      ) : !result.ok ? (
        <Card>
          <CardContent className="flex flex-col items-center gap-2 py-12">
            <p className="text-destructive text-sm">{result.message}</p>
          </CardContent>
        </Card>
      ) : result.groups.length === 0 ? (
        <Card>
          <CardContent className="flex flex-col items-center gap-2 py-12">
            <Users className="text-muted-foreground size-5" />
            <p className="text-foreground text-sm font-medium">该 Bot 未加入任何群</p>
          </CardContent>
        </Card>
      ) : (
        <div className="grid gap-2 md:grid-cols-2">
          {result.groups.map((g) => (
            <Card key={`${g.botId}-${g.groupId}`}>
              <CardContent className="flex items-center justify-between gap-3 p-4">
                <div className="min-w-0 flex-1">
                  <div className="flex items-baseline gap-2">
                    <h3 className="text-foreground truncate text-sm font-medium">
                      {g.groupName || "（未命名）"}
                    </h3>
                  </div>
                  <p className="text-muted-foreground font-mono text-xs">
                    {g.groupId}
                  </p>
                </div>
                <Badge variant="secondary" className="font-mono text-[10px]">
                  {g.memberCount}
                  {g.maxMemberCount > 0 ? ` / ${g.maxMemberCount}` : ""}
                </Badge>
              </CardContent>
            </Card>
          ))}
        </div>
      )}
    </div>
  )
}
