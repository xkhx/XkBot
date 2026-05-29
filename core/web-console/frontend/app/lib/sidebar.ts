/**
 * 侧边栏折叠状态：展开 / 收起 二态。
 *
 * - 状态持久化到 `localStorage`（key: `xkbot.console.sidebar.collapsed`）
 * - 默认展开（false），减少首次访问的视觉跳变
 * - 隐私模式 / quota 异常静默回退
 *
 * 不像主题那样需要在 `<head>` 同步注入脚本——折叠只影响 `width`，首屏出现一次
 * 200ms 的展开→收起过渡可接受，不会有内容颜色 flash。
 */
import { useCallback, useEffect, useState } from "react"

const STORAGE_KEY = "xkbot.console.sidebar.collapsed"

function readStored(): boolean {
  if (typeof window === "undefined") return false
  try {
    return localStorage.getItem(STORAGE_KEY) === "1"
  } catch {
    return false
  }
}

/** 折叠态 hook。返回 `[collapsed, toggle]`。 */
export function useSidebarCollapsed(): [boolean, () => void] {
  const [collapsed, setCollapsed] = useState<boolean>(() => readStored())

  useEffect(() => {
    try {
      if (collapsed) {
        localStorage.setItem(STORAGE_KEY, "1")
      } else {
        localStorage.removeItem(STORAGE_KEY)
      }
    } catch {
      // 隐私模式 / quota 异常静默
    }
  }, [collapsed])

  const toggle = useCallback(() => setCollapsed((c) => !c), [])

  return [collapsed, toggle]
}
