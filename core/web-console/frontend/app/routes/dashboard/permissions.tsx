import { useEffect, useMemo, useState } from "react"
import { useNavigate } from "react-router"
import {
  Loader2,
  Plus,
  Search,
  ShieldCheck,
  ShieldOff,
  Trash2,
  User,
  Users,
} from "lucide-react"

import { Card, CardContent, CardHeader, CardTitle } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Button } from "~/components/ui/button"
import { Input } from "~/components/ui/input"
import { Separator } from "~/components/ui/separator"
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
  AlertDialogTrigger,
} from "~/components/ui/alert-dialog"
import { toast } from "~/components/toast"
import { cn } from "~/lib/utils"
import {
  fetchGroupNodes,
  fetchPermissionGroups,
  fetchPermissionStatus,
  fetchUserNodes,
  setGroupNode,
  setUserNode,
  UnauthorizedError,
  type NodeRowDto,
  type PermissionGroupDto,
  type PermissionStatusDto,
  type Tristate,
} from "~/lib/api"

export function meta() {
  return [{ title: "权限 — XkBot" }]
}

type Tab = "user" | "group"

export default function PermissionsPage() {
  const navigate = useNavigate()
  const [status, setStatus] = useState<PermissionStatusDto | null>(null)
  const [tab, setTab] = useState<Tab>("user")

  // 拉 status 一次（provider 切换需要重启，所以不必轮询）
  useEffect(() => {
    let cancelled = false
    async function load() {
      try {
        const s = await fetchPermissionStatus()
        if (!cancelled) setStatus(s)
      } catch (err) {
        if (cancelled) return
        if (err instanceof UnauthorizedError) {
          navigate("/", { replace: true })
        }
      }
    }
    load()
    return () => {
      cancelled = true
    }
  }, [navigate])

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header>
        <h1 className="text-foreground flex items-center gap-2 text-2xl font-semibold tracking-tight">
          <ShieldCheck className="size-5" /> 权限管理
        </h1>
        <p className="text-muted-foreground mt-1 text-sm">
          {status === null
            ? "加载中…"
            : status.available
              ? `当前 provider：${status.provider}（支持完整管理）`
              : `当前 provider：${status.provider}（不支持 Web 编辑）`}
        </p>
      </header>

      {status === null ? (
        <Card>
          <CardContent className="flex items-center justify-center gap-2 py-16">
            <Loader2 className="size-4 animate-spin" />
            <span className="text-muted-foreground text-sm">加载中…</span>
          </CardContent>
        </Card>
      ) : !status.available ? (
        <Card>
          <CardContent className="flex flex-col items-center gap-3 py-16 text-center">
            <div className="bg-muted flex size-12 items-center justify-center rounded-full">
              <ShieldOff className="text-muted-foreground size-5" />
            </div>
            <p className="text-foreground text-sm font-medium">
              权限提供者「{status.provider}」不支持 Web 编辑
            </p>
            <p className="text-muted-foreground text-xs">
              切换到 luckperms（在 config.conf 设置 permission.provider =
              "luckperms"）后重启即可使用
            </p>
          </CardContent>
        </Card>
      ) : (
        <>
          <TabBar tab={tab} onChange={setTab} />
          {tab === "user" ? <UserPanel /> : <GroupPanel />}
        </>
      )}
    </div>
  )
}

// ----- Tab 切换 -----

function TabBar({ tab, onChange }: { tab: Tab; onChange: (t: Tab) => void }) {
  return (
    <div className="flex gap-1 rounded-md border p-1">
      <button
        type="button"
        onClick={() => onChange("user")}
        className={cn(
          "flex flex-1 items-center justify-center gap-2 rounded-sm px-3 py-1.5 text-sm transition-colors",
          tab === "user"
            ? "bg-secondary text-secondary-foreground"
            : "text-muted-foreground hover:bg-muted",
        )}
      >
        <User className="size-3.5" /> 用户
      </button>
      <button
        type="button"
        onClick={() => onChange("group")}
        className={cn(
          "flex flex-1 items-center justify-center gap-2 rounded-sm px-3 py-1.5 text-sm transition-colors",
          tab === "group"
            ? "bg-secondary text-secondary-foreground"
            : "text-muted-foreground hover:bg-muted",
        )}
      >
        <Users className="size-3.5" /> 组
      </button>
    </div>
  )
}

// ----- 用户面板 -----

function UserPanel() {
  const navigate = useNavigate()
  const [qqInput, setQqInput] = useState("")
  const [activeQq, setActiveQq] = useState<number | null>(null)
  const [nodes, setNodes] = useState<NodeRowDto[] | null>(null)
  const [loading, setLoading] = useState(false)

  async function loadNodes(qq: number) {
    setLoading(true)
    try {
      const list = await fetchUserNodes(qq)
      setNodes(list)
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      toast.error((err as Error).message)
    } finally {
      setLoading(false)
    }
  }

  function handleSearch() {
    const qq = Number(qqInput.trim())
    if (!Number.isFinite(qq) || qq <= 0) {
      toast.error("请输入有效 QQ 号")
      return
    }
    setActiveQq(qq)
    loadNodes(qq)
  }

  async function handleSetNode(req: {
    node: string
    value: Tristate
    contexts: Record<string, string>
  }) {
    if (activeQq == null) return
    const result = await setUserNode(activeQq, req)
    if (result.ok) toast.success(result.message)
    else toast.error(result.message)
    if (result.ok) await loadNodes(activeQq)
  }

  return (
    <div className="flex flex-col gap-4">
      <Card>
        <CardContent className="flex items-center gap-2 p-4">
          <User className="text-muted-foreground size-4" />
          <Input
            value={qqInput}
            onChange={(e) => setQqInput(e.target.value)}
            placeholder="输入 QQ 号"
            type="number"
            onKeyDown={(e) => {
              if (e.key === "Enter") handleSearch()
            }}
            className="h-8 flex-1"
          />
          <Button size="sm" onClick={handleSearch} disabled={!qqInput.trim()}>
            <Search className="size-3.5" />
            查看节点
          </Button>
        </CardContent>
      </Card>

      {activeQq != null && (
        <NodeListCard
          title={`用户 ${activeQq} 的节点`}
          nodes={nodes}
          loading={loading}
          onAdd={handleSetNode}
          onUnset={(node, ctx) =>
            handleSetNode({ node, value: "UNDEFINED", contexts: ctx })
          }
        />
      )}
    </div>
  )
}

// ----- 组面板 -----

function GroupPanel() {
  const navigate = useNavigate()
  const [groups, setGroups] = useState<PermissionGroupDto[] | null>(null)
  const [activeGroup, setActiveGroup] = useState<string | null>(null)
  const [nodes, setNodes] = useState<NodeRowDto[] | null>(null)
  const [loading, setLoading] = useState(false)

  // 拉组列表（10 秒一次，因为 LP /lp creategroup 后会变）
  useEffect(() => {
    let cancelled = false
    async function load() {
      try {
        const list = await fetchPermissionGroups()
        if (cancelled) return
        setGroups(list)
        // 默认激活第一个组
        if (list.length > 0 && activeGroup === null) {
          setActiveGroup(list[0].name)
        }
      } catch (err) {
        if (cancelled) return
        if (err instanceof UnauthorizedError) {
          navigate("/", { replace: true })
        }
      }
    }
    load()
    const id = setInterval(load, 10_000)
    return () => {
      cancelled = true
      clearInterval(id)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [navigate])

  async function loadNodes(group: string) {
    setLoading(true)
    try {
      const list = await fetchGroupNodes(group)
      setNodes(list)
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      toast.error((err as Error).message)
    } finally {
      setLoading(false)
    }
  }

  // activeGroup 切换时拉对应节点
  useEffect(() => {
    if (activeGroup) loadNodes(activeGroup)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [activeGroup])

  async function handleSetNode(req: {
    node: string
    value: Tristate
    contexts: Record<string, string>
  }) {
    if (!activeGroup) return
    const result = await setGroupNode(activeGroup, req)
    if (result.ok) toast.success(result.message)
    else toast.error(result.message)
    if (result.ok) await loadNodes(activeGroup)
  }

  if (groups === null) {
    return (
      <Card>
        <CardContent className="flex items-center justify-center gap-2 py-12">
          <Loader2 className="size-4 animate-spin" />
          <span className="text-muted-foreground text-sm">加载组列表…</span>
        </CardContent>
      </Card>
    )
  }
  if (groups.length === 0) {
    return (
      <Card>
        <CardContent className="flex flex-col items-center gap-2 py-12">
          <Users className="text-muted-foreground size-5" />
          <p className="text-muted-foreground text-sm">暂无 LuckPerms 组</p>
        </CardContent>
      </Card>
    )
  }

  return (
    <div className="grid gap-4 md:grid-cols-[220px_1fr]">
      <Card>
        <CardHeader>
          <CardTitle className="text-sm font-medium">组列表</CardTitle>
        </CardHeader>
        <Separator />
        <CardContent className="p-0">
          <ul>
            {groups.map((g, i) => (
              <li
                key={g.name}
                className={cn(
                  "flex cursor-pointer items-center justify-between px-4 py-2 text-sm transition-colors hover:bg-muted",
                  i > 0 && "border-border border-t",
                  activeGroup === g.name && "bg-secondary text-secondary-foreground",
                )}
                onClick={() => setActiveGroup(g.name)}
              >
                <span className="font-mono">{g.name}</span>
              </li>
            ))}
          </ul>
        </CardContent>
      </Card>

      {activeGroup && (
        <NodeListCard
          title={`组 ${activeGroup} 的节点`}
          nodes={nodes}
          loading={loading}
          onAdd={handleSetNode}
          onUnset={(node, ctx) =>
            handleSetNode({ node, value: "UNDEFINED", contexts: ctx })
          }
        />
      )}
    </div>
  )
}

// ----- 节点列表 + 添加 + 删除 -----

function NodeListCard({
  title,
  nodes,
  loading,
  onAdd,
  onUnset,
}: {
  title: string
  nodes: NodeRowDto[] | null
  loading: boolean
  onAdd: (req: {
    node: string
    value: Tristate
    contexts: Record<string, string>
  }) => Promise<void>
  onUnset: (node: string, contexts: Record<string, string>) => Promise<void>
}) {
  const [showForm, setShowForm] = useState(false)

  return (
    <Card>
      <CardHeader className="flex flex-row items-center justify-between space-y-0">
        <CardTitle className="text-sm font-medium">{title}</CardTitle>
        <Button
          variant="outline"
          size="sm"
          onClick={() => setShowForm((v) => !v)}
        >
          <Plus className="size-3.5" />
          {showForm ? "取消" : "添加节点"}
        </Button>
      </CardHeader>
      <Separator />
      {showForm && (
        <CardContent className="border-b p-4">
          <AddNodeForm
            onSubmit={async (req) => {
              await onAdd(req)
              setShowForm(false)
            }}
          />
        </CardContent>
      )}
      <CardContent className="p-0">
        {loading ? (
          <div className="flex items-center justify-center gap-2 py-12">
            <Loader2 className="size-4 animate-spin" />
            <span className="text-muted-foreground text-sm">加载中…</span>
          </div>
        ) : !nodes || nodes.length === 0 ? (
          <div className="text-muted-foreground py-12 text-center text-sm">
            暂无节点
          </div>
        ) : (
          <ul>
            {nodes.map((node, i) => (
              <NodeRow
                key={`${node.key}-${JSON.stringify(node.contexts)}-${i}`}
                node={node}
                topBorder={i > 0}
                onUnset={() => onUnset(node.key, node.contexts)}
              />
            ))}
          </ul>
        )}
      </CardContent>
    </Card>
  )
}

function NodeRow({
  node,
  topBorder,
  onUnset,
}: {
  node: NodeRowDto
  topBorder: boolean
  onUnset: () => void
}) {
  const ctxEntries = Object.entries(node.contexts)
  return (
    <li
      className={cn(
        "flex items-center gap-3 px-4 py-2.5",
        topBorder && "border-border border-t",
      )}
    >
      <Badge
        variant="outline"
        className={cn(
          "shrink-0 font-mono text-[10px]",
          node.value
            ? "border-emerald-500/30 text-emerald-700 dark:text-emerald-300"
            : "border-rose-500/30 text-rose-700 dark:text-rose-300",
        )}
      >
        {node.value ? "TRUE" : "FALSE"}
      </Badge>
      <code className="flex-1 truncate font-mono text-xs">{node.key}</code>
      <div className="flex shrink-0 items-center gap-1">
        {ctxEntries.length === 0 ? (
          <span className="text-muted-foreground text-[10px]">（全局）</span>
        ) : (
          ctxEntries.map(([k, v]) => (
            <Badge key={k} variant="secondary" className="font-mono text-[10px]">
              {k}={v}
            </Badge>
          ))
        )}
      </div>
      <AlertDialog>
        <AlertDialogTrigger asChild>
          <Button
            variant="ghost"
            size="icon-xs"
            title="删除节点"
            aria-label="删除节点"
          >
            <Trash2 className="size-3 text-destructive" />
          </Button>
        </AlertDialogTrigger>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>删除节点？</AlertDialogTitle>
            <AlertDialogDescription>
              <code className="font-mono">{node.key}</code>
              {ctxEntries.length > 0 && (
                <span className="text-muted-foreground ml-2 text-xs">
                  {ctxEntries.map(([k, v]) => `${k}=${v}`).join(", ")}
                </span>
              )}
              <span className="text-foreground/90 mt-2 block">
                取消该节点设置后将退回到 UNDEFINED（继承自父组）。
              </span>
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>取消</AlertDialogCancel>
            <AlertDialogAction onClick={onUnset}>确认删除</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </li>
  )
}

// ----- 添加节点表单 -----

function AddNodeForm({
  onSubmit,
}: {
  onSubmit: (req: {
    node: string
    value: Tristate
    contexts: Record<string, string>
  }) => Promise<void>
}) {
  const [node, setNode] = useState("")
  const [value, setValue] = useState<Tristate>("TRUE")
  const [ctxText, setCtxText] = useState("")
  const [submitting, setSubmitting] = useState(false)

  // 解析 ctx 文本：`key=value, key2=value2` 或换行
  const ctxParsed = useMemo(() => parseContexts(ctxText), [ctxText])

  async function submit() {
    if (!node.trim()) {
      toast.error("节点不能为空")
      return
    }
    setSubmitting(true)
    try {
      await onSubmit({ node: node.trim(), value, contexts: ctxParsed })
      setNode("")
      setCtxText("")
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div className="flex flex-col gap-3">
      <div className="grid grid-cols-1 gap-2 sm:grid-cols-[1fr_120px]">
        <Input
          value={node}
          onChange={(e) => setNode(e.target.value)}
          placeholder="节点 key，如 xkbot.admin"
          className="h-8 font-mono"
        />
        <Select value={value} onValueChange={(v) => setValue(v as Tristate)}>
          <SelectTrigger size="sm">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value="TRUE">TRUE（授予）</SelectItem>
            <SelectItem value="FALSE">FALSE（拒绝）</SelectItem>
          </SelectContent>
        </Select>
      </div>
      <Input
        value={ctxText}
        onChange={(e) => setCtxText(e.target.value)}
        placeholder="上下文（可选），如 qq-group=12345"
        className="h-8 font-mono text-xs"
      />
      {ctxText.trim() && Object.keys(ctxParsed).length === 0 && (
        <p className="text-amber-600 dark:text-amber-500 text-xs">
          上下文格式不正确，应为 `key=value, key2=value2`
        </p>
      )}
      <div className="flex justify-end">
        <Button size="sm" onClick={submit} disabled={submitting || !node.trim()}>
          {submitting && <Loader2 className="size-3.5 animate-spin" />}
          保存
        </Button>
      </div>
    </div>
  )
}

/** 解析 `key=value, key2=value2` 或换行分隔的上下文字符串。 */
function parseContexts(text: string): Record<string, string> {
  const result: Record<string, string> = {}
  for (const part of text.split(/[,\n]+/)) {
    const trimmed = part.trim()
    if (!trimmed) continue
    const eq = trimmed.indexOf("=")
    if (eq < 1 || eq === trimmed.length - 1) continue
    const k = trimmed.slice(0, eq).trim()
    const v = trimmed.slice(eq + 1).trim()
    if (k && v) result[k] = v
  }
  return result
}
