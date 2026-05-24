import { useEffect, useState } from "react"
import { useNavigate } from "react-router"
import { Loader2, Package, Puzzle, ShieldCheck } from "lucide-react"

import { Card, CardContent } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import { Separator } from "~/components/ui/separator"
import {
  fetchPlugins,
  UnauthorizedError,
  type PluginDto,
} from "~/lib/api"

export function meta() {
  return [{ title: "插件 — XkBot" }]
}

export default function PluginsPage() {
  const navigate = useNavigate()
  const [plugins, setPlugins] = useState<PluginDto[] | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    let cancelled = false

    async function load() {
      try {
        const list = await fetchPlugins()
        if (!cancelled) {
          setPlugins(list)
          setError(null)
        }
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
    const id = setInterval(load, 10_000)
    return () => {
      cancelled = true
      clearInterval(id)
    }
  }, [navigate])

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

      {plugins === null ? (
        <Card>
          <CardContent className="flex items-center justify-center gap-2 py-16">
            <Loader2 className="size-4 animate-spin" />
            <span className="text-muted-foreground text-sm">加载中…</span>
          </CardContent>
        </Card>
      ) : error ? (
        <Card>
          <CardContent className="flex flex-col items-center gap-2 py-16">
            <p className="text-destructive text-sm">{error}</p>
          </CardContent>
        </Card>
      ) : plugins.length === 0 ? (
        <Card>
          <CardContent className="flex flex-col items-center justify-center gap-3 px-6 py-16 text-center">
            <div className="bg-muted flex size-12 items-center justify-center rounded-full">
              <Puzzle className="text-muted-foreground size-5" />
            </div>
            <p className="text-foreground text-sm font-medium">暂无已加载插件</p>
            <p className="text-muted-foreground text-xs">
              把插件 jar 放到 plugins/ 目录后重启或 /plugin load
            </p>
          </CardContent>
        </Card>
      ) : (
        <div className="grid gap-3">
          {plugins.map((p) => (
            <PluginCard key={p.id} plugin={p} />
          ))}
        </div>
      )}
    </div>
  )
}

function PluginCard({ plugin }: { plugin: PluginDto }) {
  const authors = plugin.authors ?? []
  const depends = plugin.depends ?? []
  const softDepends = plugin.softDepends ?? []
  const permissions = plugin.permissions ?? []
  const description = plugin.description ?? ""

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
          <Badge variant="secondary" className="font-mono text-[10px]">
            v{plugin.version}
          </Badge>
        </div>

        {(depends.length > 0 ||
          softDepends.length > 0 ||
          permissions.length > 0) && (
          <>
            <Separator className="my-4" />
            <div className="flex flex-col gap-2 text-xs">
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
