import { useEffect, useRef, useState } from "react"
import { useNavigate } from "react-router"
import {
  ArrowUp,
  ChevronsDownUp,
  ChevronsUpDown,
  Loader2,
  CheckCircle2,
  Copy,
  SquareTerminal,
  Timer,
  Trash2,
  XCircle,
} from "lucide-react"

import { Card, CardContent } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Button } from "~/components/ui/button"
import { Input } from "~/components/ui/input"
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
import { CopyableText } from "~/components/copyable-text"
import { toast } from "~/components/toast"
import { cn } from "~/lib/utils"
import { parseAnsi, styleToClass } from "~/lib/ansi"
import { formatDuration, formatShortAbsolute } from "~/lib/format"
import {
  execCommand,
  UnauthorizedError,
  type ExecCommandResult,
} from "~/lib/api"
import { useRequireAdmin } from "~/lib/useRequireAdmin"
import { copyText } from "~/lib/clipboard"

export function meta() {
  return [{ title: "命令 — XkBot" }]
}

const HISTORY_KEY = "xkbot.console.execHistory"
const HISTORY_LIMIT = 50
/** 输出区域行数超过此值时默认折叠为短预览，点击"展开"查看全部。 */
const COLLAPSE_LINE_THRESHOLD = 12

interface HistoryEntry {
  /** 单调递增 id，给 React key 用，避免相同 payload 在历史里重复时 key 冲突 */
  id: number
  payload: string
  result: ExecCommandResult
  /** 客户端时间戳 ms（客户端补的，便于排序展示） */
  ranAtMs: number
}

let nextEntryId = 1

export default function ExecPage() {
  const navigate = useNavigate()
  const me = useRequireAdmin()
  const [input, setInput] = useState("")
  const [busy, setBusy] = useState(false)
  const [history, setHistory] = useState<HistoryEntry[]>([])
  // 输入栈（用户已发过的 payload 序列），↑↓ 翻
  const [inputStack, setInputStack] = useState<string[]>(() => {
    if (typeof window === "undefined") return []
    try {
      return JSON.parse(localStorage.getItem(HISTORY_KEY) ?? "[]") as string[]
    } catch {
      return []
    }
  })
  const [stackPointer, setStackPointer] = useState<number | null>(null)
  const inputRef = useRef<HTMLInputElement>(null)

  // input 输入栈持久化
  useEffect(() => {
    try {
      localStorage.setItem(
        HISTORY_KEY,
        JSON.stringify(inputStack.slice(-HISTORY_LIMIT)),
      )
    } catch {
      // 忽略 quota / SecurityError
    }
  }, [inputStack])

  async function runCommand(payload: string) {
    if (!payload.trim() || busy) return
    setBusy(true)
    try {
      const result = await execCommand(payload)
      setHistory((prev) =>
        [
          ...prev,
          {
            id: nextEntryId++,
            payload,
            result,
            ranAtMs: Date.now(),
          },
        ].slice(-HISTORY_LIMIT),
      )
      setInputStack((prev) =>
        // 与上一条相同时不重复入栈
        prev[prev.length - 1] === payload ? prev : [...prev, payload],
      )
      setInput("")
      setStackPointer(null)
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      setHistory((prev) =>
        [
          ...prev,
          {
            id: nextEntryId++,
            payload,
            result: {
              status: "failed" as const,
              errorMessage: (err as Error).message,
              output: [],
              elapsedMs: 0,
            },
            ranAtMs: Date.now(),
          },
        ].slice(-HISTORY_LIMIT),
      )
    } finally {
      setBusy(false)
      // 焦点回到输入框
      requestAnimationFrame(() => inputRef.current?.focus())
    }
  }

  function handleKeyDown(e: React.KeyboardEvent<HTMLInputElement>) {
    if (e.key === "Enter") {
      e.preventDefault()
      runCommand(input)
      return
    }
    if (e.key === "ArrowUp") {
      if (inputStack.length === 0) return
      e.preventDefault()
      const next = stackPointer === null ? inputStack.length - 1 : Math.max(0, stackPointer - 1)
      setStackPointer(next)
      setInput(inputStack[next])
      return
    }
    if (e.key === "ArrowDown") {
      if (stackPointer === null) return
      e.preventDefault()
      const next = stackPointer + 1
      if (next >= inputStack.length) {
        setStackPointer(null)
        setInput("")
      } else {
        setStackPointer(next)
        setInput(inputStack[next])
      }
    }
  }

  function clearHistory() {
    setHistory([])
  }

  if (!me) {
    return (
      <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
        <Card>
          <CardContent className="flex items-center justify-center gap-2 py-16">
            <Loader2 className="size-4 animate-spin" />
            <span className="text-muted-foreground text-sm">加载中…</span>
          </CardContent>
        </Card>
      </div>
    )
  }

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header className="flex items-end justify-between gap-4">
        <div>
          <h1 className="text-foreground flex items-center gap-2 text-2xl font-semibold tracking-tight">
            <SquareTerminal className="size-5" /> 命令执行
          </h1>
          <p className="text-muted-foreground mt-1 text-sm">
            以控制台权限（OP）执行命令；↑/↓ 翻历史。本地仅记录最近 {HISTORY_LIMIT} 条；
            输出仅本会话保留。
          </p>
        </div>
        {history.length > 0 ? (
          <AlertDialog>
            <AlertDialogTrigger asChild>
              <Button variant="outline" size="sm" className="text-destructive">
                <Trash2 className="size-3.5" />
                清空历史
              </Button>
            </AlertDialogTrigger>
            <AlertDialogContent>
              <AlertDialogHeader>
                <AlertDialogTitle>清空所有执行历史？</AlertDialogTitle>
                <AlertDialogDescription>
                  当前 {history.length} 条历史记录将被清除。已发过的命令仍可用 ↑/↓ 翻输入栈调出。
                </AlertDialogDescription>
              </AlertDialogHeader>
              <AlertDialogFooter>
                <AlertDialogCancel>取消</AlertDialogCancel>
                <AlertDialogAction variant="destructive" onClick={clearHistory}>
                  清空
                </AlertDialogAction>
              </AlertDialogFooter>
            </AlertDialogContent>
          </AlertDialog>
        ) : null}
      </header>

      <Card>
        <CardContent className="flex items-center gap-2 p-4">
          <span className="text-muted-foreground font-mono text-sm">$</span>
          <Input
            ref={inputRef}
            value={input}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={handleKeyDown}
            placeholder="输入命令，例如 plugin list / perms list / lp info"
            className="h-9 flex-1 font-mono"
            autoFocus
            disabled={busy}
          />
          <Button onClick={() => runCommand(input)} disabled={!input.trim() || busy}>
            {busy ? <Loader2 className="size-3.5 animate-spin" /> : null}
            执行
          </Button>
        </CardContent>
      </Card>

      {history.length === 0 ? (
        <Card>
          <CardContent className="flex flex-col items-center gap-2 py-12">
            <div className="bg-muted flex size-12 items-center justify-center rounded-full">
              <SquareTerminal className="text-muted-foreground size-5" />
            </div>
            <p className="text-foreground text-sm font-medium">尚未执行命令</p>
            <p className="text-muted-foreground text-xs">
              试试 <code className="font-mono">help</code> 看可用命令
            </p>
          </CardContent>
        </Card>
      ) : (
        <div className="grid gap-3">
          {[...history].reverse().map((entry) => (
            <ResultCard
              key={entry.id}
              entry={entry}
              onRerun={() => runCommand(entry.payload)}
            />
          ))}
        </div>
      )}
    </div>
  )
}

function ResultCard({
  entry,
  onRerun,
}: {
  entry: HistoryEntry
  onRerun: () => void
}) {
  const { payload, result, ranAtMs } = entry
  const outputText = result.output.join("\n")
  const lineCount = result.output.length
  const collapsible = lineCount > COLLAPSE_LINE_THRESHOLD
  const [expanded, setExpanded] = useState(!collapsible)
  const [copied, setCopied] = useState(false)

  async function handleCopyOutput() {
    if (!outputText) return
    const ok = await copyText(outputText)
    if (ok) {
      setCopied(true)
      window.setTimeout(() => setCopied(false), 1500)
    } else {
      toast.error("复制失败：当前浏览器或环境禁用了剪贴板")
    }
  }

  // 折叠时仅渲染前 N 行，避免大输出影响列表渲染性能
  const displayedText = collapsible && !expanded
    ? result.output.slice(0, COLLAPSE_LINE_THRESHOLD).join("\n")
    : outputText

  return (
    <Card>
      <CardContent className="flex flex-col gap-2 p-4">
        <div className="flex items-baseline justify-between gap-2">
          <div className="flex min-w-0 items-center gap-2">
            <span className="text-muted-foreground font-mono text-xs">$</span>
            {/* payload 不再 truncate：长命令也要看得全，让 break-all 自然换行 */}
            <CopyableText
              value={payload}
              className="text-foreground/90 min-w-0 font-mono text-sm"
              title={`复制命令：${payload}`}
            >
              <code className="break-all">{payload}</code>
            </CopyableText>
          </div>
          <div className="flex shrink-0 items-center gap-2">
            <StatusBadge status={result.status} />
            <Button
              variant="ghost"
              size="icon-xs"
              onClick={onRerun}
              title="重新执行"
              aria-label="重新执行"
            >
              <ArrowUp className="size-3" />
            </Button>
          </div>
        </div>

        {/* 输出内容：终端风格，但跟随主题（与 /dashboard/logs 一致） */}
        {result.output.length > 0 && (
          <div className="relative">
            <pre
              className={cn(
                "overflow-auto rounded-md p-3 pr-10 font-mono text-xs leading-5 whitespace-pre-wrap",
                "bg-zinc-50 text-zinc-900 dark:bg-zinc-950 dark:text-zinc-100",
                !expanded && collapsible ? "max-h-[200px]" : "max-h-[600px]",
              )}
            >
              <AnsiText text={displayedText} />
              {collapsible && !expanded ? (
                <span className="text-muted-foreground/80 mt-1 block text-[11px]">
                  …还有 {lineCount - COLLAPSE_LINE_THRESHOLD} 行已折叠
                </span>
              ) : null}
            </pre>
            {/* 输出工具栏：复制 + 展开/折叠 */}
            <div className="absolute top-2 right-2 flex gap-1">
              <button
                type="button"
                onClick={handleCopyOutput}
                className={cn(
                  "rounded p-1 transition-colors",
                  "bg-zinc-100/80 text-zinc-700 hover:bg-zinc-200",
                  "dark:bg-zinc-800/80 dark:text-zinc-300 dark:hover:bg-zinc-700",
                )}
                title={copied ? "已复制" : "复制全部输出"}
                aria-label="复制全部输出"
              >
                {copied ? (
                  <CheckCircle2 className="size-3 text-emerald-600 dark:text-emerald-400" />
                ) : (
                  <Copy className="size-3" />
                )}
              </button>
              {collapsible ? (
                <button
                  type="button"
                  onClick={() => setExpanded((v) => !v)}
                  className={cn(
                    "rounded p-1 transition-colors",
                    "bg-zinc-100/80 text-zinc-700 hover:bg-zinc-200",
                    "dark:bg-zinc-800/80 dark:text-zinc-300 dark:hover:bg-zinc-700",
                  )}
                  title={expanded ? "折叠" : "展开全部"}
                  aria-label={expanded ? "折叠输出" : "展开输出"}
                >
                  {expanded ? (
                    <ChevronsDownUp className="size-3" />
                  ) : (
                    <ChevronsUpDown className="size-3" />
                  )}
                </button>
              ) : null}
            </div>
          </div>
        )}

        {/* 错误 / 冷却信息 */}
        {result.status === "cooling" && result.remainMillis != null && (
          <p className="flex items-center gap-1 text-xs text-amber-700 dark:text-amber-400">
            <Timer className="size-3" /> 冷却中，剩余{" "}
            {(result.remainMillis / 1000).toFixed(1)} 秒
          </p>
        )}
        {(result.status === "failed" || result.status === "not_matched") &&
          result.errorMessage && (
            <p className="text-destructive text-xs break-all">
              {result.errorMessage}
            </p>
          )}

        <div className="text-muted-foreground/70 flex flex-wrap items-center gap-3 text-[10px]">
          <span title={formatShortAbsolute(ranAtMs)}>
            {new Date(ranAtMs).toLocaleTimeString()}
          </span>
          <span>耗时 {formatDuration(result.elapsedMs)}</span>
          {result.exitCode != null && <span>exit={result.exitCode}</span>}
          {lineCount > 0 && <span>{lineCount} 行</span>}
        </div>
      </CardContent>
    </Card>
  )
}

function StatusBadge({ status }: { status: ExecCommandResult["status"] }) {
  const cfg = STATUS_CONFIG[status]
  return (
    <Badge
      variant="outline"
      className={cn("inline-flex items-center gap-1 text-[10px]", cfg.className)}
    >
      <cfg.Icon className="size-2.5" />
      {cfg.label}
    </Badge>
  )
}

const STATUS_CONFIG: Record<
  ExecCommandResult["status"],
  { label: string; className: string; Icon: React.ComponentType<{ className?: string }> }
> = {
  executed: {
    label: "成功",
    className: "border-emerald-500/30 text-emerald-700 dark:text-emerald-300",
    Icon: CheckCircle2,
  },
  not_matched: {
    label: "无匹配",
    className: "text-muted-foreground",
    Icon: XCircle,
  },
  cooling: {
    label: "冷却中",
    className: "border-amber-500/30 text-amber-700 dark:text-amber-500",
    Icon: Timer,
  },
  failed: {
    label: "失败",
    className: "border-destructive/30 text-destructive",
    Icon: XCircle,
  },
}

/**
 * 把含 ANSI SGR 转义码的字符串渲染为带样式的 React 节点。
 *
 * 与 /dashboard/logs 的 LogLine 共用 [parseAnsi] / [styleToClass]：相同样式片段已合并，
 * 渲染节点数有限。
 */
function AnsiText({ text }: { text: string }) {
  const tokens = parseAnsi(text)
  return (
    <>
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
    </>
  )
}
