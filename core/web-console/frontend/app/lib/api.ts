/**
 * REST API 客户端。
 *
 * 自动带 Authorization 头；401 抛 [UnauthorizedError] 让上层登出。
 */

import { authHeader, clearToken } from "./auth"

export class UnauthorizedError extends Error {
  constructor() {
    super("Unauthorized")
    this.name = "UnauthorizedError"
  }
}

export interface BotInfo {
  id: number
  platform: string
}

export interface StatusDto {
  running: boolean
  uptimeMs: number
  version: string
  bots: BotInfo[]
  pluginsCount: number
}

export interface LogEvent {
  time: string
  level: string
  logger: string
  message: string
  thread?: string
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const resp = await fetch(path, {
    ...init,
    headers: {
      ...authHeader(),
      ...(init?.headers ?? {}),
    },
  })
  if (resp.status === 401) {
    clearToken()
    throw new UnauthorizedError()
  }
  if (!resp.ok) {
    throw new Error(`${resp.status} ${resp.statusText}`)
  }
  return (await resp.json()) as T
}

export async function fetchStatus(): Promise<StatusDto> {
  return request<StatusDto>("/api/status")
}

export async function fetchRecentLogs(limit = 200): Promise<LogEvent[]> {
  return request<LogEvent[]>(`/api/logs/recent?limit=${limit}`)
}

/**
 * 用于登录页验证 token：成功返回 true，token 错误返回 false，
 * 网络错误等其他异常向上抛。
 */
export async function verifyToken(): Promise<boolean> {
  try {
    await fetchStatus()
    return true
  } catch (err) {
    if (err instanceof UnauthorizedError) return false
    throw err
  }
}
