import { useEffect, useMemo, useState } from "react"
import { useNavigate } from "react-router"
import {
  AlertTriangle,
  Loader2,
  Package,
  Plus,
  Puzzle,
  RotateCw,
  Search,
  ShieldCheck,
  Trash2,
} from "lucide-react"

import { Card, CardContent } from "~/components/ui/card"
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
import {
  fetchPlugins,
  loadPlugin,
  reloadPlugin,
  unloadPlugin,
  UnauthorizedError,
  type PluginActionResult,
  type PluginDto,
} from "~/lib/api"

export function meta() {
  return [{ title: "插件 — XkBot" }]
}

export default function PluginsPage() {
  const navigate = useNavigate()
  const [plugins, setPlugins] = useState<PluginDto[] | null>(null)
  const [error, setError] = useState<string | null>(null)
  /** 正在执行的操作映射：key=id，value="reload"/"unload"/"load" */
  const [busy, setBusy] = useState<Record<string, string>>({})
  const [loadId, setLoadId] = useState("")
  const [search, setSearch] = useState("")

  async function refresh() {
    try {
      const list = await fetchPlugins()
      setPlugins(list)
      setError(null)
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      setError((err as Error).message)
    }
  }

  useEffect(() => {
    let cancelled = false
    let id: ReturnType<typeof setInterval> | null = null

    async function tick() {
      if (cancelled) return
      await refresh()
    }

    tick()
    id = setInterval(tick, 10_000)
    return () => {
      cancelled = true
      if (id) clearInterval(id)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [navigate])

  async function runAction(
    id: string,
    action: "load" | "unload" | "reload",
    fn: () => Promise<PluginActionResult>,
  ) {
    if (busy[id]) return
    setBusy((b) => ({ ...b, [id]: action }))
    try {
      const result = await fn()
      if (result.ok) toast.success(result.message)
      else toast.error(result.message)
      await refresh()
    } catch (err) {
      if (err instanceof UnauthorizedError) {
        navigate("/", { replace: true })
        return
      }
      toast.error((err as Error).message)
    } finally {
      setBusy((b) => {
        const { [id]: _omit, ...rest } = b
        return rest
      })
    }
  }

  async function handleManualLoad() {
    const id = loadId.trim()
    if (!id) return
    await runAction(id, "load", () => loadPlugin(id))
    setLoadId("")
  }

  /**
   * 反向依赖图：把每个插件 `depends`（硬依赖）反向填入目标的 dependents 列表。
   *
   * 例：A.depends=[B] → dependentMap.B = [A]，表示 B 不能在 A 还在的情况下卸载。
   * softDepends 不阻止卸载，所以本图不收集；后端 `JarPluginManager.unloadPlugin`
   * 也只硬拒绝硬依赖被卸载。
   */
  const dependentMap = useMemo(() => {
    const map = new Map<string, string[]>()
    if (!plugins) return map
    for (const p of plugins) {
      for (const dep of p.depends ?? []) {
        const arr = map.get(dep) ?? []
        arr.push(p.id)
        map.set(dep, arr)
      }
    }
    return map
  }, [plugins])

  /** 按 id / name / description 做大小写不敏感过滤。 */
  const visiblePlugins = useMemo(() => {
    if (!plugins) return null
    const q = search.trim().toLowerCase()
    if (!q) return plugins
    return plugins.filter(
      (p) =>
        p.id.toLowerCase().includes(q) ||
        p.name.toLowerCase().includes(q) ||
        (p.description ?? "").toLowerCase().includes(q),
    )
  }, [plugins, search])

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header>
        <h1 className="text-foreground text-2xl font-semibold tracking-tight">
          插件管理
        </h1>
        <p className="text-muted-foreground mt-1 text-sm">
          {plugins
            ? `已加载 ${plugins.length} 个插件`
            : error
              ? "加载失败"
              : "加载中…"}
        </p>
      </header>

      {/* 手动加载新插件 */}
      <Card>
        <CardContent className="flex items-center gap-2 p-4">
          <Plus className="text-muted-foreground size-4" />
          <Input
            value={loadId}
            onChange={(e) => setLoadId(e.target.value)}
            placeholder="输入插件 id 加载（jar 已在 plugins/ 目录）"
            onKeyDown={(e) => {
              if (e.key === "Enter") handleManualLoad()
            }}
            className="h-8 flex-1"
          />
          <Button
            size="sm"
            onClick={handleManualLoad}
            disabled={!loadId.trim() || !!busy[loadId.trim()]}
          >
            {busy[loadId.trim()] === "load" ? (
              <Loader2 className="size-3.5 animate-spin" />
            ) : null}
            加载
          </Button>
        </CardContent>
      </Card>

      {plugins === null ? (
        <Card>
          <CardContent className="flex items-center justify-center gap-2 py-16">
            <Loader2 className="size-4 animate-spin" />
            <span className="text-muted-foreground text-sm">加载中…</span>
          </CardContent>
        </Card>
      ) : error ? (
        <ErrorPanel message={error} onRetry={refresh} />
      ) : plugins.length === 0 ? (
        <Card>
          <CardContent className="flex flex-col items-center justify-center gap-3 px-6 py-16 text-center">
            <div className="bg-muted flex size-12 items-center justify-center rounded-full">
              <Puzzle className="text-muted-foreground size-5" />
            </div>
            <p className="text-foreground text-sm font-medium">暂无已加载插件</p>
            <p className="text-muted-foreground text-xs">
              把插件 jar 放到 plugins/ 目录后用上面的输入框加载，或重启进程
            </p>
          </CardContent>
        </Card>
      ) : (
        <>
          {/* 搜索框：> 0 条时才显示，避免空状态干扰 */}
          <Card>
            <CardContent className="flex items-center gap-2 p-3">
              <Search className="text-muted-foreground size-4" />
              <Input
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="按 id / 名称 / 描述搜索..."
                className="h-7 flex-1"
              />
              {search && (
                <span className="text-muted-foreground text-xs">
                  {visiblePlugins?.length ?? 0} / {plugins.length}
                </span>
              )}
            </CardContent>
          </Card>
          {visiblePlugins && visiblePlugins.length === 0 ? (
            <Card>
              <CardContent className="flex flex-col items-center gap-2 py-12">
                <p className="text-muted-foreground text-sm">无匹配插件</p>
              </CardContent>
            </Card>
          ) : (
            <div className="grid gap-3">
              {(visiblePlugins ?? []).map((p) => (
                <PluginCard
                  key={p.id}
                  plugin={p}
                  busy={busy[p.id]}
                  dependents={dependentMap.get(p.id) ?? []}
                  onReload={() =>
                    runAction(p.id, "reload", () => reloadPlugin(p.id))
                  }
                  onUnload={() =>
                    runAction(p.id, "unload", () => unloadPlugin(p.id))
              }
            />
          ))}
            </div>
          )}
        </>
      )}
    </div>
  )
}

function PluginCard({
  plugin,
  busy,
  dependents,
  onReload,
  onUnload,
}: {
  plugin: PluginDto
  busy?: string
  dependents: string[]
  onReload: () => void
  onUnload: () => void
}) {
  const authors = plugin.authors ?? []
  const depends = plugin.depends ?? []
  const softDepends = plugin.softDepends ?? []
  const permissions = plugin.permissions ?? []
  const description = plugin.description ?? ""

  const blockedByDependents = dependents.length > 0

  return (
    <Card className="overflow-hidden">
      <CardContent className="p-5">
        <div className="flex items-start justify-between gap-4">
          <div className="min-w-0 flex-1">
            <div className="flex flex-wrap items-baseline gap-2">
              <h3 className="text-foreground text-base font-medium tracking-tight">
                {plugin.name}
              </h3>
              <span className="text-muted-foreground font-mono text-xs">
                {plugin.id}
              </span>
            </div>
            {description && (
              <p className="text-foreground/80 mt-1.5 text-sm">{description}</p>
            )}
            {authors.length > 0 && (
              <p className="text-muted-foreground mt-1 text-xs">
                {authors.join(", ")}
              </p>
            )}
          </div>
          <div className="flex shrink-0 items-center gap-2">
            <Badge variant="secondary" className="font-mono text-[10px]">
              v{plugin.version}
            </Badge>
            <Button
              variant="outline"
              size="icon-sm"
              onClick={onReload}
              disabled={!!busy}
              title="重载插件"
              aria-label="重载插件"
            >
              {busy === "reload" ? (
                <Loader2 className="size-3.5 animate-spin" />
              ) : (
                <RotateCw className="size-3.5" />
              )}
            </Button>
            <UnloadButton
              plugin={plugin}
              busy={busy}
              dependents={dependents}
              blocked={blockedByDependents}
              onConfirm={onUnload}
            />
          </div>
        </div>

        {(depends.length > 0 ||
          softDepends.length > 0 ||
          permissions.length > 0 ||
          dependents.length > 0) && (
          <>
            <Separator className="my-4" />
            <div className="flex flex-col gap-2 text-xs">
              {dependents.length > 0 && (
                <DepRow
                  icon={<AlertTriangle className="size-3 text-amber-500" />}
                  label="被依赖"
                  items={dependents}
                />
              )}
              {depends.length > 0 && (
                <DepRow
                  icon={<Package className="size-3" />}
                  label="依赖"
                  items={depends}
                />
              )}
              {softDepends.length > 0 && (
                <DepRow
                  icon={<Package className="size-3 opacity-60" />}
                  label="软依赖"
                  items={softDepends}
                />
              )}
              {permissions.length > 0 && (
                <DepRow
                  icon={<ShieldCheck className="size-3" />}
                  label="权限节点"
                  items={permissions}
                  mono
                />
              )}
            </div>
          </>
        )}
      </CardContent>
    </Card>
  )
}

/**
 * 卸载按钮 + 二次确认对话框。
 *
 * - 被硬依赖时整体 disabled，不允许打开对话框（避免无意义的弹窗 → 失败 → banner 循环）
 * - 弹窗 Description 展示插件名 / id，提示操作不可逆
 * - 软依赖只显示 warning，不阻止；硬依赖在 disable 时 title 已经提示原因
 */
function UnloadButton({
  plugin,
  busy,
  dependents,
  blocked,
  onConfirm,
}: {
  plugin: PluginDto
  busy?: string
  dependents: string[]
  blocked: boolean
  onConfirm: () => void
}) {
  const triggerDisabled = !!busy || blocked
  const triggerTitle = blocked
    ? `被 ${dependents.join(", ")} 依赖，无法卸载`
    : "卸载插件"
  return (
    <AlertDialog>
      <AlertDialogTrigger asChild>
        <Button
          variant="destructive"
          size="icon-sm"
          disabled={triggerDisabled}
          title={triggerTitle}
          aria-label="卸载插件"
        >
          {busy === "unload" ? (
            <Loader2 className="size-3.5 animate-spin" />
          ) : (
            <Trash2 className="size-3.5" />
          )}
        </Button>
      </AlertDialogTrigger>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>
            卸载插件 <span className="font-mono">{plugin.name}</span>?
          </AlertDialogTitle>
          <AlertDialogDescription>
            <span className="text-muted-foreground font-mono text-xs">
              {plugin.id} v{plugin.version}
            </span>
            <span className="text-foreground/90 mt-2 block">
              卸载后该插件注册的命令、事件订阅、定时任务、服务都会被回收，需要重新加载才能恢复。
            </span>
          </AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter>
          <AlertDialogCancel>取消</AlertDialogCancel>
          <AlertDialogAction onClick={onConfirm}>确认卸载</AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  )
}

function DepRow(props: {
  icon: React.ReactNode
  label: string
  items: string[]
  mono?: boolean
}) {
  return (
    <div className="flex items-start gap-3">
      <div className="text-muted-foreground flex w-20 shrink-0 items-center gap-1.5">
        {props.icon}
        <span>{props.label}</span>
      </div>
      <div className="flex flex-1 flex-wrap gap-1.5">
        {props.items.map((item) => (
          <Badge
            key={item}
            variant="outline"
            className={props.mono ? "font-mono text-[10px]" : "text-[10px]"}
          >
            {item}
          </Badge>
        ))}
      </div>
    </div>
  )
}
