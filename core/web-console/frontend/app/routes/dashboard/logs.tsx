import { useCallback, useEffect, useMemo, useRef, useState } from "react"
import { Pause, Play, Trash2 } from "lucide-react"

import { Button } from "~/components/ui/button"
import { Card } from "~/components/ui/card"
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
 * 日志级别专用色。
 *
 * 日志容器始终用深底（与终端体验一致，不跟随浅色主题），所以这里写死
 * 适配深底的高对比色，**不**用 text-rose-500 之类的全局语义色——后者在
 * 浅色主题下会被映射为深色，与深底冲突。
 */
const LEVEL_COLOR: Record<string, string> = {
  ERROR: "text-rose-400",
  WARN: "text-amber-300",
  INFO: "text-sky-400",
  DEBUG: "text-zinc-400",
  TRACE: "text-zinc-500",
}

export default function LogsPage() {
  const [logs, setLogs] = useState<LogEvent[]>([])
  const [paused, setPaused] = useState(false)
  const [autoScroll, setAutoScroll] = useState(true)
  const [level, setLevel] = useState<Level>("ALL")
  const [connected, setConnected] = useState(false)

  const pausedBufferRef = useRef<LogEvent[]>([])
  const pausedRef = useRef(paused)
  const scrollRef = useRef<HTMLDivElement>(null)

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
      onOpen: () => setConnected(true),
      onClose: () => setConnected(false),
    })
    stream.start()
    return () => stream.stop()
  }, [onMessage])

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
    if (level === "ALL") return logs
    return logs.filter((log) => log.level === level)
  }, [logs, level])

  function handleClear() {
    setLogs([])
    pausedBufferRef.current = []
  }

  return (
    <div className="flex h-svh max-w-full flex-col p-8">
      <header className="mb-4 flex items-end justify-between">
        <div>
          <h1 className="text-foreground text-2xl font-semibold tracking-tight">
            实时日志
          </h1>
          <p className="text-muted-foreground mt-1 flex items-center gap-2 text-sm">
            <span
              className={cn(
                "size-1.5 rounded-full",
                connected
                  ? "bg-emerald-500 shadow-[0_0_4px] shadow-emerald-500/60"
                  : "bg-muted-foreground",
              )}
            />
            {connected ? "已连接" : "连接中…"}
            <span className="text-muted-foreground/60">·</span>
            <span className="font-mono tabular-nums">{filtered.length}</span> 条
          </p>
        </div>

        <div className="flex items-center gap-2">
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
          // 始终深底浅字：日志区像 IDE 终端面板一样不跟随主题，避免浅色下深字+深底
          className="h-full overflow-y-auto bg-zinc-950 font-mono text-[12.5px] leading-[1.55] text-zinc-100"
        >
          {filtered.length === 0 ? (
            <div className="flex h-full items-center justify-center text-zinc-500">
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
  const color = LEVEL_COLOR[event.level] ?? "text-zinc-400"
  const tokens = useMemo(() => parseAnsi(event.message), [event.message])
  return (
    <div className="-mx-2 flex gap-2 px-2 py-0.5 transition-colors hover:bg-white/5">
      <span className="shrink-0 tabular-nums text-zinc-500">{event.time}</span>
      <span className={cn("w-12 shrink-0 font-semibold", color)}>
        {event.level}
      </span>
      <span className="shrink-0 text-cyan-400/80">{event.logger}</span>
      <span className="break-all whitespace-pre-wrap text-zinc-100">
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
