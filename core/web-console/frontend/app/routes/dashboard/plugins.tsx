import { useOutletContext } from "react-router"
import { Puzzle } from "lucide-react"

import { Card, CardContent } from "~/components/ui/card"
import { Badge } from "~/components/ui/badge"
import type { StatusDto } from "~/lib/api"

export function meta() {
  return [{ title: "插件 — XkBot" }]
}

interface OutletCtx {
  status: StatusDto | null
}

export default function PluginsPage() {
  const { status } = useOutletContext<OutletCtx>()

  return (
    <div className="mx-auto flex max-w-5xl flex-col gap-6 p-8">
      <header>
        <h1 className="text-foreground text-2xl font-semibold tracking-tight">
          插件管理
        </h1>
        <p className="text-muted-foreground mt-1 text-sm">
          已加载 {status?.pluginsCount ?? 0} 个插件
        </p>
      </header>

      <Card>
        <CardContent className="flex flex-col items-center justify-center gap-3 px-6 py-16 text-center">
          <div className="bg-muted flex size-12 items-center justify-center rounded-full">
            <Puzzle className="text-muted-foreground size-5" />
          </div>
          <div>
            <p className="text-foreground text-sm font-medium">
              详细插件列表暂未开放
            </p>
            <p className="text-muted-foreground mt-1 text-xs">
              第二阶段将支持启停 / 重载 / 详情查看
            </p>
          </div>
          <Badge variant="secondary" className="font-mono text-[10px]">
            {status?.pluginsCount ?? 0} loaded
          </Badge>
        </CardContent>
      </Card>
    </div>
  )
}
