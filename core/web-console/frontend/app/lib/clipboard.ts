/**
 * 跨环境复制文本到剪贴板。
 *
 * 浏览器 `navigator.clipboard.writeText` 仅在 **secure context**（https / localhost）
 * 下可用；HTTP 下从公网 IP 访问控制台时该 API 直接是 undefined 或抛 NotAllowedError。
 *
 * 本 helper 优先用现代 API，失败时回退到老式 `document.execCommand('copy')`：
 * 创建临时 textarea → select → execCommand。execCommand 已被标记 deprecated 但在
 * 主流浏览器（Chrome / Edge / Firefox / Safari）下仍然可用，HTTP 公网部署也能 work。
 *
 * @returns true = 成功，false = 失败（两个路径都没成功，调用方应当给用户反馈）
 */
export async function copyText(text: string): Promise<boolean> {
  // 路径 1：现代 Async Clipboard API（secure context）
  try {
    if (
      typeof navigator !== "undefined" &&
      navigator.clipboard?.writeText &&
      typeof window !== "undefined" &&
      window.isSecureContext
    ) {
      await navigator.clipboard.writeText(text)
      return true
    }
  } catch {
    // 权限被拒绝 / Doc 不可用等，继续 fallback
  }

  // 路径 2：execCommand 兜底
  if (typeof document === "undefined") return false
  try {
    const ta = document.createElement("textarea")
    ta.value = text
    // 让 textarea 在视觉上完全消失，但能 select：position fixed + opacity 0
    // 用 readOnly 避免某些手机上拉起键盘
    ta.readOnly = true
    ta.style.position = "fixed"
    ta.style.top = "0"
    ta.style.left = "0"
    ta.style.width = "1px"
    ta.style.height = "1px"
    ta.style.opacity = "0"
    ta.style.pointerEvents = "none"
    document.body.appendChild(ta)

    // iOS Safari 需要 contentEditable + 范围选择，这里走通用路径已够
    ta.focus()
    ta.select()
    ta.setSelectionRange(0, text.length)

    const ok = document.execCommand("copy")
    document.body.removeChild(ta)
    return ok
  } catch {
    return false
  }
}
