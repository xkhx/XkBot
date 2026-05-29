import { useCallback, useEffect, useMemo, useRef, useState } from "react"
import { Pause, Play, RotateCw, Search, Trash2 } from "lucide-react"

import { Button } from "~/components/ui/button"
import { Card } from "~/components/ui/card"
import { Input } from "~/components/ui/input"
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "~/components/ui/select"
import { cn } from "~/lib/utils"
import type { LogEvent } from "~/lib/api"
import { LogStream } from "~/lib/ws"
import { parseAnsi, styleToClass } from "~/lib/ansi"

export function meta() {
  return [{ title: "日志 — XkBot" }]
}

const MAX_BUFFER = 1000
const LEVEL_OPTIONS = ["ALL", "ERROR", "WARN", "INFO", "DEBUG"] as const
type Level = (typeof LEVEL_OPTIONS)[number]

/**
 * 日志级别专用色（双主题）。
 *
 * 跟随主题切换：浅色用深一些、对比度足的色阶；深色用亮色阶保持终端感。
 * 不直接用全局语义色（text-rose-500 等）：浅 / 深主题下它们的解析结果可能与
 * 日志背景冲突，写死 700/300 各档更稳。
 */
const LEVEL_COLOR: Record<string, string> = {
  ERROR: "text-rose-700 dark:text-rose-400",
  WARN: "text-amber-700 dark:text-amber-300",
  INFO: "text-sky-700 dark:text-sky-400",
  DEBUG: "text-zinc-600 dark:text-zinc-400",
  TRACE: "text-zinc-500 dark:text-zinc-500",
}

export default function LogsPage() {
  const [logs, setLogs] = useState<LogEvent[]>([])
  const [paused, setPaused] = useState(false)
  const [autoScroll, setAutoScroll] = useState(true)
  const [level, setLevel] = useState<Level>("ALL")
  const [connected, setConnected] = useState(false)
  const [search, setSearch] = useState("")
  // 重连状态：尝试次数 + 下次重连的 epoch ms（用于显示"下次 Xs 后"倒计时）
  const [reconnectAttempt, setReconnectAttempt] = useState(0)
  const [reconnectAt, setReconnectAt] = useState<number | null>(null)
  const [now, setNow] = useState(() => Date.now())

  const pausedBufferRef = useRef<LogEvent[]>([])
  const pausedRef = useRef(paused)
  const scrollRef = useRef<HTMLDivElement>(null)
  const streamRef = useRef<LogStream | null>(null)

  pausedRef.current = paused

  const onMessage = useCallback((event: LogEvent) => {
    if (pausedRef.current) {
      // 暂停期间收到的日志也保存，恢复时一并刷入
      pausedBufferRef.current.push(event)
      return
    }
    setLogs((prev) => {
      const next = [...prev, event]
      if (next.length > MAX_BUFFER) next.splice(0, next.length - MAX_BUFFER)
      return next
    })
  }, [])

  // 启动 WebSocket
  useEffect(() => {
    const stream = new LogStream({
      onMessage,
      onOpen: () => {
        setConnected(true)
        setReconnectAttempt(0)
        setReconnectAt(null)
      },
      onClose: () => setConnected(false),
      onReconnectScheduled: (attempt, scheduledAt) => {
        setReconnectAttempt(attempt)
        setReconnectAt(scheduledAt)
      },
    })
    streamRef.current = stream
    stream.start()
    return () => {
      stream.stop()
      streamRef.current = null
    }
  }, [onMessage])

  // 重连倒计时 1s tick：未连接且有 reconnectAt 时启用
  useEffect(() => {
    if (connected || reconnectAt === null) return
    const id = setInterval(() => setNow(Date.now()), 1000)
    return () => clearInterval(id)
  }, [connected, reconnectAt])

  // 暂停切换：恢复时把缓冲区刷进来
  useEffect(() => {
    if (!paused && pausedBufferRef.current.length > 0) {
      const buffered = pausedBufferRef.current
      pausedBufferRef.current = []
      setLogs((prev) => {
        const next = [...prev, ...buffered]
        if (next.length > MAX_BUFFER) next.splice(0, next.length - MAX_BUFFER)
        return next
      })
    }
  }, [paused])

  // 自动滚动到底部
  useEffect(() => {
    if (!autoScroll) return
    const el = scrollRef.current
    if (el) el.scrollTop = el.scrollHeight
  }, [logs, autoScroll])

  const filtered = useMemo(() => {
    let list = logs
    if (level !== "ALL") list = list.filter((log) => log.level === level)
    if (search) {
      const q = search.toLowerCase()
      list = list.filter(
        (log) =>
          log.message.toLowerCase().includes(q) ||
          log.logger.toLowerCase().includes(q),
      )
    }
    return list
  }, [logs, level, search])

  function handleClear() {
    setLogs([])
    pausedBufferRef.current = []
  }

  return (
    <div className="flex h-svh max-w-full flex-col p-8">
      <header className="mb-4 flex items-end justify-between gap-4">
        <div className="min-w-0">
          <h1 className="text-foreground text-2xl font-semibold tracking-tight">
            实时日志
          </h1>
          <p className="text-muted-foreground mt-1 flex flex-wrap items-center gap-2 text-sm">
            <span
              className={cn(
                "size-1.5 rounded-full",
                connected
                  ? "bg-emerald-500 shadow-[0_0_4px] shadow-emerald-500/60"
                  : reconnectAt !== null
                    ? "bg-amber-500 shadow-[0_0_4px] shadow-amber-500/60"
                    : "bg-muted-foreground",
              )}
            />
            {connected ? (
              "已连接"
            ) : reconnectAt !== null ? (
              <>
                <span>重试中（第 {reconnectAttempt} 次</span>
                <span className="text-muted-foreground/80">
                  ，{Math.max(0, Math.ceil((reconnectAt - now) / 1000))}s 后）
                </span>
                <Button
                  variant="outline"
                  size="xs"
                  onClick={() => streamRef.current?.reconnectNow()}
                >
                  <RotateCw className="size-3" />
                  立即重连
                </Button>
              </>
            ) : (
              "连接中…"
            )}
            <span className="text-muted-foreground/60">·</span>
            <span className="font-mono tabular-nums">{filtered.length}</span> 条
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="relative">
            <Search className="text-muted-foreground absolute top-1/2 left-2 size-3.5 -translate-y-1/2" />
            <Input
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="搜索消息 / logger..."
              className="h-7 w-44 pl-7 text-xs"
            />
          </div>

          <Select value={level} onValueChange={(v) => setLevel(v as Level)}>
            <SelectTrigger className="w-32" size="sm">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {LEVEL_OPTIONS.map((l) => (
                <SelectItem key={l} value={l}>
                  {l === "ALL" ? "全部级别" : l}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>

          <Button
            variant={autoScroll ? "secondary" : "outline"}
            size="sm"
            onClick={() => setAutoScroll((v) => !v)}
          >
            自动滚动
          </Button>

          <Button
            variant="outline"
            size="icon-sm"
            onClick={() => setPaused((v) => !v)}
            title={paused ? "继续" : "暂停"}
            aria-label={paused ? "继续" : "暂停"}
          >
            {paused ? <Play className="size-3.5" /> : <Pause className="size-3.5" />}
          </Button>

          <Button
            variant="outline"
            size="icon-sm"
            onClick={handleClear}
            title="清空"
            aria-label="清空"
          >
            <Trash2 className="size-3.5" />
          </Button>
        </div>
      </header>

      <Card className="min-h-0 flex-1 overflow-hidden p-0">
        <div
          ref={scrollRef}
          // 跟随主题：浅色用稍冷的浅灰底（保留"终端感"，与卡片背景拉开层次），
          // 深色用近黑深底高对比浅字。
          className="h-full overflow-y-auto bg-zinc-50 font-mono text-[12.5px] leading-[1.55] text-zinc-900 dark:bg-zinc-950 dark:text-zinc-100"
        >
          {filtered.length === 0 ? (
            <div className="flex h-full items-center justify-center text-zinc-500 dark:text-zinc-500">
              {paused ? "已暂停" : "等待日志…"}
            </div>
          ) : (
            <div className="px-4 py-3">
              {filtered.map((log, i) => (
                <LogLine key={i} event={log} />
              ))}
            </div>
          )}
        </div>
      </Card>
    </div>
  )
}

function LogLine({ event }: { event: LogEvent }) {
  const color = LEVEL_COLOR[event.level] ?? "text-zinc-600 dark:text-zinc-400"
  const tokens = useMemo(() => parseAnsi(event.message), [event.message])
  return (
    <div className="-mx-2 flex gap-2 px-2 py-0.5 transition-colors hover:bg-black/5 dark:hover:bg-white/5">
      <span className="shrink-0 tabular-nums text-zinc-500 dark:text-zinc-500">{event.time}</span>
      <span className={cn("w-12 shrink-0 font-semibold", color)}>
        {event.level}
      </span>
      <span className="shrink-0 text-cyan-700 dark:text-cyan-400/80">{event.logger}</span>
      <span className="break-all whitespace-pre-wrap text-zinc-900 dark:text-zinc-100">
        {tokens.map((tok, i) => {
          const cls = styleToClass(tok.style)
          return cls ? (
            <span key={i} className={cls}>
              {tok.text}
            </span>
          ) : (
            <span key={i}>{tok.text}</span>
          )
        })}
      </span>
    </div>
  )
}
