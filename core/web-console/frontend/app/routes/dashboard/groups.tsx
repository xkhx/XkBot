import { useEffect, useState } from "react"
import { useNavigate } from "react-router"
import { Loader2, MessageSquare, RefreshCw, Send, Users } from "lucide-react"

import { Card, CardContent } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Button } from "~/components/ui/button"
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select"
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "~/components/ui/alert-dialog"
import { toast } from "~/components/toast"
import { ErrorPanel } from "~/components/error-panel"
import { CopyableText } from "~/components/copyable-text"
import { cn } from "~/lib/utils"
import {
  fetchGroupBots,
  fetchGroups,
  sendGroupMessage,
  UnauthorizedError,
  type GroupDto,
  type GroupListResult,
} from "~/lib/api"

/** 与后端 GROUP_MESSAGE_MAX_LEN 对齐。 */
const MESSAGE_MAX_LEN = 4500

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
  const [reloadKey, setReloadKey] = useState(0)

  // 拉 bot 列表
  useEffect(() => {
    let cancelled = false
    async function loadBots() {
      try {
        const list = await fetchGroupBots()
        if (cancelled) return
        setBots(list)
        // 优先级：URL query ?bot= → localStorage → 第一个
        if (list.length === 0) {
          setSelectedBot(null)
          return
        }
        const fromQuery = Number(new URLSearchParams(window.location.search).get("bot"))
        const stored = Number(localStorage.getItem(SELECTED_BOT_KEY))
        const initial =
          fromQuery && list.includes(fromQuery)
            ? fromQuery
            : stored && list.includes(stored)
              ? stored
              : list[0]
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
  }, [selectedBot, navigate, reloadKey])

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
            <Select
              value={selectedBot != null ? String(selectedBot) : ""}
              onValueChange={(v) => setSelectedBot(Number(v))}
            >
              <SelectTrigger size="sm" className="w-32 font-mono">
                <SelectValue placeholder="选择 Bot" />
              </SelectTrigger>
              <SelectContent>
                {bots.map((id) => (
                  <SelectItem key={id} value={String(id)}>
                    {id}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
          <div className="flex-1" />
          <Button
            variant="outline"
            size="sm"
            onClick={() => setReloadKey((k) => k + 1)}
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
        <ErrorPanel
          message={error}
          onRetry={() => {
            setError(null)
            setReloadKey((k) => k + 1)
          }}
          retrying={loading}
        />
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
            <GroupCard key={`${g.botId}-${g.groupId}`} group={g} />
          ))}
        </div>
      )}
    </div>
  )
}

/**
 * 单条群卡片：左边名字+ID+成员数，右边「发送消息」按钮（点击弹 dialog）。
 *
 * 把 dialog state 下沉到每张卡片内部，避免父组件维护一个 Map<groupId, openState>。
 */
function GroupCard({ group: g }: { group: GroupDto }) {
  const navigate = useNavigate()
  const [open, setOpen] = useState(false)
  const [text, setText] = useState("")
  const [sending, setSending] = useState(false)

  async function handleSend() {
    const trimmed = text.trim()
    if (!trimmed) {
      toast.error("消息不能为空")
      return
    }
    if (trimmed.length > MESSAGE_MAX_LEN) {
      toast.error(`消息过长（最长 ${MESSAGE_MAX_LEN} 字符）`)
      return
    }
    setSending(true)
    try {
      const result = await sendGroupMessage(g.botId, g.groupId, trimmed)
      if (result.ok) {
        toast.success(
          result.messageId
            ? `已发送（messageId=${result.messageId}）`
            : "已发送",
        )
        setText("")
        setOpen(false)
      } else {
        toast.error(result.message)
      }
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      toast.error((err as Error).message)
    } finally {
      setSending(false)
    }
  }

  return (
    <Card>
      <CardContent className="flex items-center justify-between gap-3 p-4">
        <div className="min-w-0 flex-1">
          <div className="flex items-baseline gap-2">
            <h3 className="text-foreground truncate text-sm font-medium">
              {g.groupName || "（未命名）"}
            </h3>
          </div>
          <p className="text-muted-foreground font-mono text-xs">
            <CopyableText value={String(g.groupId)} title={`复制群号 ${g.groupId}`}>
              {g.groupId}
            </CopyableText>
          </p>
        </div>
        <Badge variant="secondary" className="font-mono text-[10px]">
          {g.memberCount}
          {g.maxMemberCount > 0 ? ` / ${g.maxMemberCount}` : ""}
        </Badge>
        <Button
          variant="default"
          size="sm"
          onClick={() => setOpen(true)}
          title="发送消息"
          className="shrink-0"
        >
          <MessageSquare className="size-3.5" />
          发送消息
        </Button>
      </CardContent>

      <AlertDialog open={open} onOpenChange={setOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>
              发送到「{g.groupName || g.groupId}」
            </AlertDialogTitle>
            <AlertDialogDescription>
              <span className="text-muted-foreground font-mono text-xs">
                Bot {g.botId} → 群 {g.groupId}
              </span>
            </AlertDialogDescription>
          </AlertDialogHeader>

          <div className="flex flex-col gap-2">
            <textarea
              value={text}
              onChange={(e) => setText(e.target.value)}
              placeholder="输入消息内容（仅纯文本）"
              rows={5}
              maxLength={MESSAGE_MAX_LEN}
              autoFocus
              onKeyDown={(e) => {
                // Ctrl/Cmd + Enter 快捷发送，符合 IM 类 UI 习惯
                if ((e.ctrlKey || e.metaKey) && e.key === "Enter") {
                  e.preventDefault()
                  if (!sending) handleSend()
                }
              }}
              className={cn(
                "border-input placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-ring/50 min-h-24 w-full resize-y rounded-lg border bg-transparent px-2.5 py-1.5 text-sm transition-colors outline-none focus-visible:ring-3 disabled:pointer-events-none disabled:cursor-not-allowed disabled:opacity-50 dark:bg-input/30",
              )}
            />
            <div className="text-muted-foreground flex items-center justify-between text-[10px]">
              <span>Ctrl/⌘ + Enter 快捷发送</span>
              <span>
                {text.length} / {MESSAGE_MAX_LEN}
              </span>
            </div>
          </div>

          <AlertDialogFooter>
            <AlertDialogCancel disabled={sending}>取消</AlertDialogCancel>
            <AlertDialogAction
              variant="default"
              onClick={(e) => {
                // 阻止 radix 默认关闭，等接口返回再决定开关
                e.preventDefault()
                handleSend()
              }}
              disabled={sending || !text.trim()}
            >
              {sending ? (
                <Loader2 className="size-3.5 animate-spin" />
              ) : (
                <Send className="size-3.5" />
              )}
              发送
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </Card>
  )
}
