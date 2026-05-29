import * as React from "react"
import { Toast as ToastPrimitive } from "radix-ui"
import { CheckCircle2, Info, X, XCircle } from "lucide-react"

import { cn } from "~/lib/utils"

/**
 * 全局 Toast 通知。
 *
 * 设计选择：
 * - 自己写 + 复用 `radix-ui` 的 Toast primitive，无新依赖（项目已有 radix-ui 聚合包）
 * - 用 React Context 暴露 `toast.success / .error / .info`，任意组件可调
 * - 右下角堆叠展示；最多保留 5 条；5 秒自动消失
 * - 进出动画：tw-animate-css 的 `data-[state=open|closed]:animate-in/out`
 *
 * 用法：
 * ```tsx
 * // root.tsx 包一层 <ToastProvider>...</ToastProvider>
 * // 业务代码：
 * import { toast } from "~/components/toast"
 * toast.success("插件已重载")
 * toast.error("卸载失败：被 X 依赖")
 * ```
 */

export type ToastVariant = "success" | "error" | "info"

export interface ToastItem {
  id: number
  variant: ToastVariant
  message: string
}

const MAX_TOASTS = 5
/** 默认 5s 自动消失。错误信息往往更长，单独配 8s 避免用户读不完。 */
const DEFAULT_DURATION_MS = 5000
const ERROR_DURATION_MS = 8000

// ----------------------------------------------------------------------------
// 全局派发器：在 Provider 挂载时设置；之后任意位置调用 `toast.success(...)` 直接派发。
// ----------------------------------------------------------------------------

let dispatch: ((variant: ToastVariant, message: string) => void) | null = null
let nextId = 1

function publish(variant: ToastVariant, message: string) {
  if (!dispatch) {
    // Provider 未挂载（SSR / 早期渲染）：降级到 console，避免静默丢失
    if (typeof console !== "undefined") {
      console.warn(`[toast:${variant}] ${message}`)
    }
    return
  }
  dispatch(variant, message)
}

export const toast = {
  success: (message: string) => publish("success", message),
  error: (message: string) => publish("error", message),
  info: (message: string) => publish("info", message),
}

// ----------------------------------------------------------------------------
// Provider：挂在 root 里，渲染 Viewport + 所有 active toast
// ----------------------------------------------------------------------------

export function ToastProvider({ children }: { children: React.ReactNode }) {
  const [items, setItems] = React.useState<ToastItem[]>([])

  // 全局派发器注册
  React.useEffect(() => {
    dispatch = (variant, message) => {
      const item: ToastItem = { id: nextId++, variant, message }
      setItems((prev) => {
        const next = [...prev, item]
        // 超过上限时丢弃最旧
        return next.length > MAX_TOASTS ? next.slice(-MAX_TOASTS) : next
      })
    }
    return () => {
      dispatch = null
    }
  }, [])

  const dismiss = React.useCallback((id: number) => {
    setItems((prev) => prev.filter((t) => t.id !== id))
  }, [])

  return (
    <ToastPrimitive.Provider swipeDirection="right" duration={DEFAULT_DURATION_MS}>
      {children}
      {items.map((item) => (
        <ToastItemView key={item.id} item={item} onDismiss={() => dismiss(item.id)} />
      ))}
      <ToastPrimitive.Viewport
        className={cn(
          "fixed bottom-0 right-0 z-[100] flex max-h-screen w-full flex-col gap-2 p-4",
          "sm:bottom-4 sm:right-4 sm:top-auto sm:max-w-sm sm:flex-col-reverse",
        )}
      />
    </ToastPrimitive.Provider>
  )
}

// ----------------------------------------------------------------------------
// 单条 toast 视图
// ----------------------------------------------------------------------------

const VARIANT_CONFIG: Record<
  ToastVariant,
  {
    Icon: React.ComponentType<{ className?: string }>
    iconClass: string
    borderClass: string
  }
> = {
  success: {
    Icon: CheckCircle2,
    iconClass: "text-emerald-600 dark:text-emerald-400",
    borderClass: "border-emerald-500/30",
  },
  error: {
    Icon: XCircle,
    iconClass: "text-destructive",
    borderClass: "border-destructive/30",
  },
  info: {
    Icon: Info,
    iconClass: "text-foreground/70",
    borderClass: "border-border",
  },
}

function ToastItemView({
  item,
  onDismiss,
}: {
  item: ToastItem
  onDismiss: () => void
}) {
  const cfg = VARIANT_CONFIG[item.variant]
  // error 类延长到 8s；其它保持 5s。读完长错误信息更从容。
  const duration = item.variant === "error" ? ERROR_DURATION_MS : DEFAULT_DURATION_MS
  return (
    <ToastPrimitive.Root
      duration={duration}
      onOpenChange={(open) => {
        if (!open) onDismiss()
      }}
      className={cn(
        "bg-background data-[state=open]:animate-in data-[state=closed]:animate-out data-[state=closed]:fade-out-0",
        "data-[state=open]:slide-in-from-right-4 data-[state=closed]:slide-out-to-right-4",
        "data-[swipe=cancel]:translate-x-0 data-[swipe=end]:translate-x-(--radix-toast-swipe-end-x)",
        "data-[swipe=move]:translate-x-(--radix-toast-swipe-move-x) data-[swipe=move]:transition-none",
        "flex items-start gap-2.5 rounded-lg border p-3 pr-8 shadow-lg",
        cfg.borderClass,
      )}
    >
      <cfg.Icon className={cn("mt-0.5 size-4 shrink-0", cfg.iconClass)} />
      <ToastPrimitive.Description className="text-foreground/90 flex-1 text-sm break-words">
        {item.message}
      </ToastPrimitive.Description>
      <ToastPrimitive.Close
        aria-label="关闭"
        className="text-muted-foreground hover:text-foreground absolute right-1.5 top-1.5 rounded-md p-1 transition-colors"
      >
        <X className="size-3" />
      </ToastPrimitive.Close>
    </ToastPrimitive.Root>
  )
}
