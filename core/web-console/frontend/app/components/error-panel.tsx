import { AlertCircle, RotateCw } from "lucide-react"

import { Button } from "~/components/ui/button"
import { Card, CardContent } from "~/components/ui/card"
import { cn } from "~/lib/utils"

/**
 * 统一的"加载失败"占位面板：图标 + 错误消息 + 「重试」按钮。
 *
 * 替换之前各页用一行 `<p className="text-destructive">{error}</p>` 的简陋写法——
 * 用户除了 F5 没有其它手段恢复。
 *
 * @param message 错误描述
 * @param onRetry 点击"重试"按钮的回调；不传则不显示按钮（仅展示）
 * @param retrying 重试请求进行中时禁用按钮防双击
 * @param className 容器额外类名，比如调整高度
 */
export function ErrorPanel({
  message,
  onRetry,
  retrying = false,
  className,
}: {
  message: string
  onRetry?: () => void
  retrying?: boolean
  className?: string
}) {
  return (
    <Card className={className}>
      <CardContent className="flex flex-col items-center gap-3 py-12">
        <div className="bg-destructive/10 text-destructive flex size-10 items-center justify-center rounded-full">
          <AlertCircle className="size-5" />
        </div>
        <div className="flex flex-col items-center gap-1">
          <p className="text-foreground text-sm font-medium">加载失败</p>
          <p className="text-muted-foreground max-w-md text-center text-xs">{message}</p>
        </div>
        {onRetry ? (
          <Button
            variant="outline"
            size="sm"
            onClick={onRetry}
            disabled={retrying}
            className="mt-1"
          >
            <RotateCw className={cn("size-3.5", retrying && "animate-spin")} />
            {retrying ? "重试中…" : "重试"}
          </Button>
        ) : null}
      </CardContent>
    </Card>
  )
}
