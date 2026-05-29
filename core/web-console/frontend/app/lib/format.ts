/**
 * 时间 / 数字格式化工具。
 *
 * 全站统一入口：避免 5 个页面用 5 种实现导致显示不一致。
 */

// ---------------- 数字 ----------------

/** 千分位数字（中文 locale）：12345 → "12,345"。null/undefined 视为 0。 */
export function formatNumber(n: number | null | undefined): string {
  return (n ?? 0).toLocaleString("zh-CN")
}

// ---------------- 时长（已经是毫秒数，展示"消耗了多久" / "还有多久"）----------------

/**
 * 时长粗略人话：500ms / 12 秒 / 5 分钟 / 2 小时 / 1 天。
 * 用于"剩余冷却时间"、"距今多久"等场景；不需要秒级精度。
 *
 * 兼容旧 status.tsx / cooldowns.tsx 的 formatHeartbeat 写法。
 */
export function formatDuration(ms: number): string {
  const abs = Math.max(0, ms)
  if (abs < 1000) return `${abs}ms`
  const s = Math.floor(abs / 1000)
  if (s < 60) return `${s} 秒`
  const m = Math.floor(s / 60)
  if (m < 60) return `${m} 分钟`
  const h = Math.floor(m / 60)
  if (h < 24) return `${h} 小时`
  const d = Math.floor(h / 24)
  return `${d} 天`
}

/**
 * 服务运行时长精细版：3天 5时 12分 / 5分 30秒。
 * 用在 status 页 uptime 展示，比 formatDuration 更细。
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

// ---------------- 时间戳（绝对 / 相对）----------------

/**
 * 绝对时间：YYYY-MM-DD HH:mm:ss（本地时区）。
 *
 * @param withSeconds 是否带秒；默认 true。session 创建时间这种场景可关掉
 */
export function formatAbsolute(ms: number, withSeconds: boolean = true): string {
  const d = new Date(ms)
  const pad = (n: number) => n.toString().padStart(2, "0")
  const head = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
  return withSeconds ? `${head}:${pad(d.getSeconds())}` : head
}

/**
 * 简短绝对时间：MM-DD HH:mm:ss（用于审计 / 日志这种"今年范围内"的场景）。
 */
export function formatShortAbsolute(ms: number): string {
  const d = new Date(ms)
  const pad = (n: number) => n.toString().padStart(2, "0")
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

/**
 * 相对时间："刚刚 / 2 分钟前 / 3 小时前 / 5 天前"。
 *
 * 用法：标签 + tooltip = `<span title={formatAbsolute(t)}>{formatRelative(t)}</span>`
 * 让用户一眼看清"是不是最近"，hover 看精确时间。
 *
 * @param ms epoch millis，未来时间会显示"X 秒后"
 * @param now 时间基准；默认 Date.now()，测试用
 */
export function formatRelative(ms: number, now: number = Date.now()): string {
  const diff = now - ms
  const future = diff < 0
  const abs = Math.abs(diff)
  const suffix = future ? "后" : "前"
  if (abs < 5_000) return future ? "即将" : "刚刚"
  const s = Math.floor(abs / 1000)
  if (s < 60) return `${s} 秒${suffix}`
  const m = Math.floor(s / 60)
  if (m < 60) return `${m} 分钟${suffix}`
  const h = Math.floor(m / 60)
  if (h < 24) return `${h} 小时${suffix}`
  const d = Math.floor(h / 24)
  if (d < 30) return `${d} 天${suffix}`
  const mo = Math.floor(d / 30)
  if (mo < 12) return `${mo} 个月${suffix}`
  const y = Math.floor(d / 365)
  return `${y} 年${suffix}`
}
