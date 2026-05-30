import { useState } from "react"
import { Check, Copy } from "lucide-react"

import { cn } from "~/lib/utils"
import { copyText } from "~/lib/clipboard"
import { toast } from "~/components/toast"

/**
 * 把长字符串包成"hover 显示复制图标，点击复制 + 短暂打勾反馈"。
 *
 * 设计：
 * - 文本本身保持原样可见（不截断），样式由调用方通过 `className` 决定（mono 等）
 * - 复制按钮 hover 才出现，避免分散注意力；focus-visible 也显示，给键盘可访问性
 * - 复制成功后 1.5s 内图标变 ✓，给用户明确反馈
 *
 * 不做 toast：避免每次复制都弹一次 toast 刷屏；UI 内嵌反馈足够。
 *
 * @param value 真正要复制的字符串（可能与 children 不同，例如 children 截断显示）
 * @param children 显示出来的内容；为 undefined 时渲染 [value] 本身
 * @param className 容器类名（应用到 wrapper span）
 * @param iconClassName 复制图标尺寸 / 位置微调
 */
export function CopyableText({
  value,
  children,
  className,
  iconClassName,
  title,
}: {
  value: string
  children?: React.ReactNode
  className?: string
  iconClassName?: string
  title?: string
}) {
  const [copied, setCopied] = useState(false)

  async function handleCopy(e: React.MouseEvent) {
    e.stopPropagation()
    e.preventDefault()
    const ok = await copyText(value)
    if (ok) {
      setCopied(true)
      window.setTimeout(() => setCopied(false), 1500)
    } else {
      // 两条路径都失败了（权限被拒 / 沙盒禁用 / iframe 限制等）
      // 给个明确反馈，避免用户以为按钮坏了
      toast.error("复制失败：当前浏览器或环境禁用了剪贴板")
    }
  }

  return (
    <span className={cn("group/copy inline-flex items-center gap-1", className)} title={title ?? value}>
      <span className="min-w-0">{children ?? value}</span>
      <button
        type="button"
        onClick={handleCopy}
        className={cn(
          "shrink-0 rounded p-0.5 opacity-0 transition-opacity group-hover/copy:opacity-100 focus-visible:opacity-100",
          "hover:bg-muted focus-visible:bg-muted text-muted-foreground hover:text-foreground",
          "outline-none focus-visible:ring-1 focus-visible:ring-ring",
          iconClassName,
        )}
        aria-label={copied ? "已复制" : "复制"}
        title={copied ? "已复制" : "复制"}
      >
        {copied ? (
          <Check className="size-3 text-emerald-600 dark:text-emerald-400" />
        ) : (
          <Copy className="size-3" />
        )}
      </button>
    </span>
  )
}
