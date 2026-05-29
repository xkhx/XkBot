/**
 * 极简 ANSI SGR 转义码解析器。
 *
 * 只解析 `ESC[<params>m` 的 SGR（Select Graphic Rendition）序列，足够覆盖：
 * - 重置：0
 * - 粗体：1（bright = 1 在大多数终端等价于亮色）
 * - dim：2
 * - 下划线：4
 * - 前景色：30-37 / 90-97（亮色）
 * - 背景色：40-47 / 100-107（亮色）
 *
 * 不支持的特性（直接吞掉对应序列）：
 * - 24-bit truecolor `38;2;r;g;b`
 * - 256-color `38;5;n`
 * - 闪烁 / 反色 / 隐藏 / 删除线
 * - 所有非 SGR 的 CSI 序列（光标移动 / 清屏 / 等）
 *
 * 设计选择：返回 `AnsiToken[]`，每个 token 携带文本片段 + 该片段累积的样式 class。
 * 调用方按 token 渲染 `<span class={...}>` 即可。
 */

export interface AnsiTextStyle {
  /** 前景色 class，如 `text-emerald-400`；空串表示用容器默认色。 */
  fg: string
  /** 背景色 class，如 `bg-amber-500/30`；空串表示透明。 */
  bg: string
  bold: boolean
  dim: boolean
  underline: boolean
}

export interface AnsiToken {
  text: string
  style: AnsiTextStyle
}

const EMPTY_STYLE: AnsiTextStyle = {
  fg: "",
  bg: "",
  bold: false,
  dim: false,
  underline: false,
}

/**
 * SGR 颜色码到 Tailwind class 的映射。
 *
 * 双主题选色：
 * - 浅色主题（默认色阶 700）：在 bg-zinc-50 浅底上有足够对比度
 * - 深色主题（dark: 前缀，色阶 400/300）：在 bg-zinc-950 深底上保留终端"亮色"感
 *
 * 这样无论日志 / 命令输出区域哪个主题都能读清。
 */
const FG_COLORS: Record<number, string> = {
  30: "text-zinc-700 dark:text-zinc-500", // black
  31: "text-rose-700 dark:text-rose-400",
  32: "text-emerald-700 dark:text-emerald-400",
  33: "text-amber-700 dark:text-amber-300",
  34: "text-sky-700 dark:text-sky-400",
  35: "text-fuchsia-700 dark:text-fuchsia-400",
  36: "text-cyan-700 dark:text-cyan-400",
  37: "text-zinc-800 dark:text-zinc-200", // white
  // 亮色变体
  90: "text-zinc-600 dark:text-zinc-400",
  91: "text-rose-600 dark:text-rose-300",
  92: "text-emerald-600 dark:text-emerald-300",
  93: "text-amber-600 dark:text-amber-200",
  94: "text-sky-600 dark:text-sky-300",
  95: "text-fuchsia-600 dark:text-fuchsia-300",
  96: "text-cyan-600 dark:text-cyan-300",
  97: "text-zinc-900 dark:text-white",
}

const BG_COLORS: Record<number, string> = {
  40: "bg-zinc-300/40 dark:bg-zinc-800/50",
  41: "bg-rose-500/20 dark:bg-rose-500/30",
  42: "bg-emerald-500/20 dark:bg-emerald-500/30",
  43: "bg-amber-500/20 dark:bg-amber-500/30",
  44: "bg-sky-500/20 dark:bg-sky-500/30",
  45: "bg-fuchsia-500/20 dark:bg-fuchsia-500/30",
  46: "bg-cyan-500/20 dark:bg-cyan-500/30",
  47: "bg-zinc-200/40 dark:bg-zinc-300/30",
  100: "bg-zinc-400/40 dark:bg-zinc-700/50",
  101: "bg-rose-400/20 dark:bg-rose-400/30",
  102: "bg-emerald-400/20 dark:bg-emerald-400/30",
  103: "bg-amber-400/20 dark:bg-amber-400/30",
  104: "bg-sky-400/20 dark:bg-sky-400/30",
  105: "bg-fuchsia-400/20 dark:bg-fuchsia-400/30",
  106: "bg-cyan-400/20 dark:bg-cyan-400/30",
  107: "bg-zinc-100/40 dark:bg-zinc-200/30",
}

/** 解析单条 SGR 参数序列，更新累积样式。 */
function applySgr(style: AnsiTextStyle, params: number[]): AnsiTextStyle {
  // 空参等价于 [0]（reset）
  const codes = params.length === 0 ? [0] : params
  let fg = style.fg
  let bg = style.bg
  let bold = style.bold
  let dim = style.dim
  let underline = style.underline

  let i = 0
  while (i < codes.length) {
    const code = codes[i]
    switch (code) {
      case 0:
        fg = ""
        bg = ""
        bold = false
        dim = false
        underline = false
        break
      case 1:
        bold = true
        break
      case 2:
        dim = true
        break
      case 4:
        underline = true
        break
      case 22:
        bold = false
        dim = false
        break
      case 24:
        underline = false
        break
      case 38:
        // 38;5;n 或 38;2;r;g;b：跳过对应参数，不实现
        if (codes[i + 1] === 5) i += 2
        else if (codes[i + 1] === 2) i += 4
        break
      case 39:
        fg = ""
        break
      case 48:
        if (codes[i + 1] === 5) i += 2
        else if (codes[i + 1] === 2) i += 4
        break
      case 49:
        bg = ""
        break
      default:
        if (code in FG_COLORS) fg = FG_COLORS[code]
        else if (code in BG_COLORS) bg = BG_COLORS[code]
        // 未识别的 code 静默忽略
        break
    }
    i += 1
  }
  return { fg, bg, bold, dim, underline }
}

/**
 * 解析 ANSI 文本为 token 数组。
 *
 * - `ESC[...m` 序列被剥离，更新当前样式
 * - 其它 CSI 序列 `ESC[...<letter>` 被吞掉但不影响样式
 * - 普通字符累积到当前 token
 *
 * 连续相同样式的字符不会拆分成多个 token，减少 React 节点数量。
 */
export function parseAnsi(text: string): AnsiToken[] {
  if (!text.includes("\x1b")) {
    // 快速路径：无任何转义码就一段
    return text.length === 0 ? [] : [{ text, style: EMPTY_STYLE }]
  }

  const tokens: AnsiToken[] = []
  let style: AnsiTextStyle = EMPTY_STYLE
  let buffer = ""
  let i = 0

  function flush() {
    if (buffer.length > 0) {
      // 与上一段同样式则合并
      const last = tokens[tokens.length - 1]
      if (last && stylesEqual(last.style, style)) {
        last.text += buffer
      } else {
        tokens.push({ text: buffer, style })
      }
      buffer = ""
    }
  }

  while (i < text.length) {
    const ch = text[i]
    // CSI 序列：ESC [
    if (ch === "\x1b" && text[i + 1] === "[") {
      flush()
      i += 2
      // 收集参数直到字母（CSI final byte 在 0x40-0x7E）
      let paramStr = ""
      while (i < text.length) {
        const c = text[i]
        const code = c.charCodeAt(0)
        if (code >= 0x40 && code <= 0x7e) {
          // final byte
          if (c === "m") {
            // SGR
            const params = paramStr === ""
              ? []
              : paramStr.split(";").map((p) => Number(p) || 0)
            style = applySgr(style, params)
          }
          // 其它 final byte（如 K=擦除、A=光标上移）忽略
          i += 1
          break
        }
        paramStr += c
        i += 1
      }
      continue
    }
    buffer += ch
    i += 1
  }
  flush()
  return tokens
}

function stylesEqual(a: AnsiTextStyle, b: AnsiTextStyle): boolean {
  return (
    a.fg === b.fg &&
    a.bg === b.bg &&
    a.bold === b.bold &&
    a.dim === b.dim &&
    a.underline === b.underline
  )
}

/** 把 [AnsiTextStyle] 转成 Tailwind class 字符串。 */
export function styleToClass(style: AnsiTextStyle): string {
  const parts: string[] = []
  if (style.fg) parts.push(style.fg)
  if (style.bg) parts.push(style.bg)
  if (style.bold) parts.push("font-bold")
  if (style.dim) parts.push("opacity-60")
  if (style.underline) parts.push("underline")
  return parts.join(" ")
}
