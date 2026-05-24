/**
 * 时间格式化工具。
 */

export function formatUptime(ms: number): string {
  const seconds = Math.floor(ms / 1000)
  const days = Math.floor(seconds / 86400)
  const hours = Math.floor((seconds % 86400) / 3600)
  const minutes = Math.floor((seconds % 3600) / 60)
  const secs = seconds % 60

  const parts: string[] = []
  if (days > 0) parts.push(`${days}天`)
  if (hours > 0 || days > 0) parts.push(`${hours}时`)
  parts.push(`${minutes}分`)
  if (days === 0 && hours === 0) parts.push(`${secs}秒`)
  return parts.join(" ")
}
