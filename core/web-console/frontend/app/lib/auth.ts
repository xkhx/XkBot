/**
 * Token 管理：localStorage 持久化 + 内存缓存。
 *
 * 浏览器 WebSocket 不支持自定义请求头，所以 WS 链接通过 query 传 token；
 * REST 接口走 Authorization: Bearer。
 */

const STORAGE_KEY = "xkbot.web.token"

let cached: string | null =
  typeof window !== "undefined" ? localStorage.getItem(STORAGE_KEY) : null

export function getToken(): string | null {
  return cached
}

export function setToken(token: string) {
  cached = token
  if (typeof window !== "undefined") {
    localStorage.setItem(STORAGE_KEY, token)
  }
}

export function clearToken() {
  cached = null
  if (typeof window !== "undefined") {
    localStorage.removeItem(STORAGE_KEY)
  }
}

export function authHeader(): Record<string, string> {
  const token = getToken()
  return token ? { Authorization: `Bearer ${token}` } : {}
}
