/**
 * WebSocket 日志流客户端：自动重连 + 指数退避。
 *
 * 浏览器原生 WebSocket 无法自定义 Authorization 头，token 通过 ?token= query 传递；
 * 后端 TokenAuth.isValid 同时支持 Authorization 头和 query token。
 */

import { getToken } from "./auth"
import { API_BASE, type LogEvent } from "./api"

export interface LogStreamOptions {
  onMessage: (event: LogEvent) => void
  onOpen?: () => void
  onClose?: () => void
  onError?: (err: Event) => void
}

export class LogStream {
  private ws: WebSocket | null = null
  private closed = false
  private reconnectAttempts = 0
  private reconnectTimer: ReturnType<typeof setTimeout> | null = null

  constructor(private opts: LogStreamOptions) {}

  start() {
    this.closed = false
    this.connect()
  }

  stop() {
    this.closed = true
    if (this.reconnectTimer) {
      clearTimeout(this.reconnectTimer)
      this.reconnectTimer = null
    }
    if (this.ws) {
      try {
        this.ws.close()
      } catch {}
      this.ws = null
    }
  }

  private connect() {
    const token = getToken() ?? ""
    // 优先用配置的 API_BASE 推 WS host（dev 时拆分前后端）；否则取浏览器当前 location
    let wsUrl: string
    if (API_BASE) {
      // API_BASE 形如 http://127.0.0.1:8090；把 http(s):// 替换为 ws(s)://
      wsUrl = API_BASE.replace(/^http/, "ws")
    } else {
      const proto = location.protocol === "https:" ? "wss:" : "ws:"
      wsUrl = `${proto}//${location.host}`
    }
    const url = `${wsUrl}/ws/logs?token=${encodeURIComponent(token)}`

    const ws = new WebSocket(url)
    this.ws = ws

    ws.onopen = () => {
      this.reconnectAttempts = 0
      this.opts.onOpen?.()
    }

    ws.onmessage = (msg) => {
      try {
        const event = JSON.parse(msg.data) as LogEvent
        this.opts.onMessage(event)
      } catch (e) {
        console.warn("解析日志事件失败", e)
      }
    }

    ws.onerror = (err) => {
      this.opts.onError?.(err)
    }

    ws.onclose = () => {
      this.ws = null
      this.opts.onClose?.()
      if (!this.closed) this.scheduleReconnect()
    }
  }

  private scheduleReconnect() {
    // 指数退避：1s → 2s → 4s → 8s ... 上限 30s
    const delay = Math.min(1000 * 2 ** this.reconnectAttempts, 30_000)
    this.reconnectAttempts++
    this.reconnectTimer = setTimeout(() => this.connect(), delay)
  }
}
