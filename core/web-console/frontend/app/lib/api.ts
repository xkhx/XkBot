/**
 * REST API 客户端。
 *
 * 自动带 Authorization 头；401 抛 [UnauthorizedError] 让上层登出。
 */

import { authHeader, clearToken } from "./auth"

/**
 * API 服务端基址。
 *
 * - 默认空字符串：前后端同源部署（jar 里 SPA + 后端共用 `host:port`）
 * - 开发场景可在 `.env.local` 设置 `VITE_API_BASE=http://127.0.0.1:8090`
 *   让 Vite dev server 与 Ktor 后端拆分启动
 *
 * 末尾不带斜杠；调用方传相对路径如 `/api/status`，最终请求 URL 为 `${API_BASE}${path}`。
 */
export const API_BASE: string = (
  import.meta.env.VITE_API_BASE as string | undefined
)?.replace(/\/$/, "") ?? ""

export class UnauthorizedError extends Error {
  constructor() {
    super("Unauthorized")
    this.name = "UnauthorizedError"
  }
}

export interface BotInfo {
  id: number
  platform: string
  sessionLabel: string
  connectionType: string
  connected: boolean
  lastHeartbeatAgoMs: number | null
  canReconnect: boolean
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

export interface PluginDto {
  id: string
  name: string
  version: string
  description: string
  authors: string[]
  depends: string[]
  softDepends: string[]
  permissions: string[]
}

export interface CommandStatItem {
  command: string
  count: number
  lastExecutedAtMs: number
}

export interface LatencyStats {
  avgMs: number
  p95Ms: number
  maxMs: number
  sampleCount: number
}

export interface CommandStatsDto {
  totalCount: number
  items: CommandStatItem[]
  latency: LatencyStats | null
}

export interface PluginActionResult {
  ok: boolean
  message: string
}

// ----- 配置（只读） -----

export interface ConfigDto {
  database: {
    driver: string
    url: string
    user: string
    password: string
    pool: { maxSize: number; idleTimeoutMillis: number }
  }
  permission: {
    provider: string
    luckperms: { storageMethod: string; autoDownloadDeps: boolean }
    insufficientMessage: string
  }
  command: { prefixes: string[] }
  serialization: { binary: string }
  protocol: {
    onebot: {
      forwardWs: {
        enabled: boolean
        url: string
        accessToken: string
        botId: number
      }
      reverseWs: {
        enabled: boolean
        host: string
        port: number
        path: string
        accessToken: string
      }
      sendRateLimit: {
        enabled: boolean
        perSecond: number
        burst: number
      }
    }
  }
  webConsole: {
    enabled: boolean
    host: string
    port: number
    adminToken: string
    allowRemote: boolean
    enableLogStream: boolean
  }
  cooldowns: Record<
    string,
    {
      window: string
      capacity: number
      persistent: boolean | null
      strategy: string
    }
  >
}

/** 已脱敏字段路径（与后端 ConfigSensitiveFields 保持一致）。 */
export const SENSITIVE_CONFIG_PATHS: ReadonlySet<string> = new Set([
  "database.password",
  "protocol.onebot.forwardWs.accessToken",
  "protocol.onebot.reverseWs.accessToken",
  "webConsole.adminToken",
])

// ----- 冷却 -----

export interface CooldownEntryDto {
  keyEncoded: string
  remainMillis: number
}

export interface CooldownRuleDto {
  name: string
  activeEntries: CooldownEntryDto[]
}

export interface CooldownActionResult {
  ok: boolean
  message: string
}

// ----- 群列表 -----

export interface GroupDto {
  botId: number
  groupId: number
  groupName: string
  memberCount: number
  maxMemberCount: number
}

export interface GroupListResult {
  ok: boolean
  message: string
  groups: GroupDto[]
}

export interface SendGroupMessageRequest {
  text: string
}

export interface SendGroupMessageResult {
  ok: boolean
  message: string
  messageId: string | null
}

// ----- 命令执行 -----

export interface ExecCommandResult {
  status: "executed" | "not_matched" | "cooling" | "failed"
  exitCode?: number | null
  remainMillis?: number | null
  errorMessage?: string | null
  output: string[]
  elapsedMs: number
}

// ----- 权限管理 -----

export type Tristate = "TRUE" | "FALSE" | "UNDEFINED"

export interface NodeRowDto {
  key: string
  value: boolean
  contexts: Record<string, string>
}

/** 继承（父组）行；与节点编辑分离的专用数据形状。 */
export interface InheritanceRowDto {
  groupName: string
  value: boolean
  contexts: Record<string, string>
}

export interface PermissionGroupDto {
  name: string
  displayName: string
  weight: number
}

export interface PermissionStatusDto {
  provider: string
  available: boolean
}

export interface PermissionActionResult {
  ok: boolean
  message: string
}

export interface SetNodeRequest {
  node: string
  value: Tristate
  contexts?: Record<string, string>
}

/** 加入 / 解除继承请求。 */
export interface SetInheritanceRequest {
  parent: string
  add: boolean
  contexts?: Record<string, string>
}

// ----- 操作审计 -----

export interface AuditEntry {
  id: number
  timeMs: number
  source: string
  type: string
  target: string
  ok: boolean
  message: string
}

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const resp = await fetch(`${API_BASE}${path}`, {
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

export async function fetchPlugins(): Promise<PluginDto[]> {
  return request<PluginDto[]>("/api/plugins")
}

export async function fetchBots(): Promise<BotInfo[]> {
  return request<BotInfo[]>("/api/bots")
}

export async function reconnectBot(
  sessionLabel: string,
): Promise<PluginActionResult> {
  return request<PluginActionResult>(
    `/api/bots/${encodeURIComponent(sessionLabel)}/reconnect`,
    { method: "POST" },
  )
}

export async function loadPlugin(id: string): Promise<PluginActionResult> {
  return request<PluginActionResult>(
    `/api/plugins/${encodeURIComponent(id)}/load`,
    { method: "POST" },
  )
}

export async function unloadPlugin(id: string): Promise<PluginActionResult> {
  return request<PluginActionResult>(
    `/api/plugins/${encodeURIComponent(id)}/unload`,
    { method: "POST" },
  )
}

export async function reloadPlugin(id: string): Promise<PluginActionResult> {
  return request<PluginActionResult>(
    `/api/plugins/${encodeURIComponent(id)}/reload`,
    { method: "POST" },
  )
}

export async function fetchCommandStats(): Promise<CommandStatsDto> {
  return request<CommandStatsDto>("/api/stats")
}

export async function fetchRecentLogs(limit = 200): Promise<LogEvent[]> {
  return request<LogEvent[]>(`/api/logs/recent?limit=${limit}`)
}

export async function fetchConfig(): Promise<ConfigDto> {
  return request<ConfigDto>("/api/config")
}

export async function fetchCooldowns(): Promise<CooldownRuleDto[]> {
  return request<CooldownRuleDto[]>("/api/cooldowns")
}

/** 清单个冷却桶（rule + keyEncoded 定位）。 */
export async function resetCooldownEntry(
  rule: string,
  keyEncoded: string,
): Promise<CooldownActionResult> {
  return request<CooldownActionResult>("/api/cooldowns/reset-entry", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ rule, keyEncoded }),
  })
}

/** 清整条规则的全部冷却桶。 */
export async function resetCooldownRule(
  rule: string,
): Promise<CooldownActionResult> {
  return request<CooldownActionResult>("/api/cooldowns/reset-rule", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ rule }),
  })
}

/** 清空全部内联冷却。 */
export async function resetCooldownAll(): Promise<CooldownActionResult> {
  return request<CooldownActionResult>("/api/cooldowns/reset-all", {
    method: "POST",
  })
}

export async function fetchGroupBots(): Promise<number[]> {
  return request<number[]>("/api/groups/bots")
}

export async function fetchGroups(botId: number): Promise<GroupListResult> {
  return request<GroupListResult>(`/api/groups?bot=${botId}`)
}

/**
 * 发送群消息（纯文本）。
 *
 * 业务结果在 body 中通过 ok/message 表达，HTTP 仍 200；
 * 仅当 token 失效或参数明显错误才会拿到 4xx。
 */
export async function sendGroupMessage(
  botId: number,
  groupId: number,
  text: string,
): Promise<SendGroupMessageResult> {
  return request<SendGroupMessageResult>(
    `/api/groups/${botId}/${groupId}/messages`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ text }),
    },
  )
}

export async function execCommand(payload: string): Promise<ExecCommandResult> {
  return request<ExecCommandResult>("/api/exec", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ payload }),
  })
}

export async function fetchAudit(opts?: {
  limit?: number
  type?: string
  q?: string
  source?: "memory" | "persistent"
  offset?: number
}): Promise<AuditEntry[]> {
  const params = new URLSearchParams()
  if (opts?.limit) params.set("limit", String(opts.limit))
  if (opts?.type) params.set("type", opts.type)
  if (opts?.q) params.set("q", opts.q)
  if (opts?.source) params.set("source", opts.source)
  if (opts?.offset) params.set("offset", String(opts.offset))
  const qs = params.toString()
  return request<AuditEntry[]>(`/api/audit${qs ? `?${qs}` : ""}`)
}

export async function fetchPermissionStatus(): Promise<PermissionStatusDto> {
  return request<PermissionStatusDto>("/api/permissions/status")
}

export async function fetchUserNodes(qq: number): Promise<NodeRowDto[]> {
  return request<NodeRowDto[]>(`/api/permissions/users/${qq}/nodes`)
}

export async function setUserNode(
  qq: number,
  req: SetNodeRequest,
): Promise<PermissionActionResult> {
  return request<PermissionActionResult>(`/api/permissions/users/${qq}/nodes`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(req),
  })
}

export async function fetchPermissionGroups(): Promise<PermissionGroupDto[]> {
  return request<PermissionGroupDto[]>("/api/permissions/groups")
}

export async function fetchGroupNodes(name: string): Promise<NodeRowDto[]> {
  return request<NodeRowDto[]>(
    `/api/permissions/groups/${encodeURIComponent(name)}/nodes`,
  )
}

export async function setGroupNode(
  name: string,
  req: SetNodeRequest,
): Promise<PermissionActionResult> {
  return request<PermissionActionResult>(
    `/api/permissions/groups/${encodeURIComponent(name)}/nodes`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(req),
    },
  )
}

export async function fetchUserInheritance(
  qq: number,
): Promise<InheritanceRowDto[]> {
  return request<InheritanceRowDto[]>(
    `/api/permissions/users/${qq}/inheritance`,
  )
}

export async function setUserInheritance(
  qq: number,
  req: SetInheritanceRequest,
): Promise<PermissionActionResult> {
  return request<PermissionActionResult>(
    `/api/permissions/users/${qq}/inheritance`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(req),
    },
  )
}

export async function fetchGroupInheritance(
  name: string,
): Promise<InheritanceRowDto[]> {
  return request<InheritanceRowDto[]>(
    `/api/permissions/groups/${encodeURIComponent(name)}/inheritance`,
  )
}

export async function setGroupInheritance(
  name: string,
  req: SetInheritanceRequest,
): Promise<PermissionActionResult> {
  return request<PermissionActionResult>(
    `/api/permissions/groups/${encodeURIComponent(name)}/inheritance`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(req),
    },
  )
}

// ----- 账号 / 会话 -----

export interface MeDto {
  id: number
  username: string
  role: "admin" | "user" | "superadmin"
  createdAt: number
  lastLoginAt: number | null
}

export interface LoginResponse {
  ok: boolean
  message?: string
  token?: string
}

export interface AccountDto {
  id: number
  username: string
  role: "admin" | "user" | "superadmin"
  createdAt: number
  lastLoginAt: number | null
}

export interface AccountActionResult {
  ok: boolean
  message: string
}

export interface CreateAccountResponse {
  ok: boolean
  message: string
  account: AccountDto | null
}

export async function login(
  username: string,
  password: string,
): Promise<LoginResponse> {
  // login 不带现有 token，但走 fetch 直接打过去；request() 会自动加 Authorization 头
  // 即便 token 过期也无所谓——后端 /api/auth/login 不校验
  const resp = await fetch(`${API_BASE}/api/auth/login`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username, password }),
  })
  if (!resp.ok && resp.status !== 200) {
    // 429 / 5xx 等：仍尝试解析 body，让 UI 显示后端 message
  }
  return (await resp.json()) as LoginResponse
}

export async function logout(): Promise<AccountActionResult> {
  return request<AccountActionResult>("/api/auth/logout", { method: "POST" })
}

// ----- 会话管理（自助）-----

export interface SessionDto {
  id: number
  createdAt: number
  lastUsedAt: number
  userAgent: string | null
  remoteAddr: string | null
  isCurrent: boolean
}

export interface RevokeSessionResult {
  ok: boolean
  message: string
}

export async function fetchMySessions(): Promise<SessionDto[]> {
  return request<SessionDto[]>("/api/auth/sessions")
}

export async function revokeSession(id: number): Promise<RevokeSessionResult> {
  return request<RevokeSessionResult>(`/api/auth/sessions/${id}`, { method: "DELETE" })
}

export async function fetchMe(): Promise<MeDto> {
  return request<MeDto>("/api/auth/me")
}

export async function changeOwnPassword(
  oldPassword: string,
  newPassword: string,
): Promise<AccountActionResult> {
  return request<AccountActionResult>("/api/auth/password", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ oldPassword, newPassword }),
  })
}

export async function fetchAccounts(): Promise<AccountDto[]> {
  return request<AccountDto[]>("/api/accounts")
}

export async function createAccount(
  username: string,
  password: string,
  role: "admin" | "user" | "superadmin",
): Promise<CreateAccountResponse> {
  return request<CreateAccountResponse>("/api/accounts", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ username, password, role }),
  })
}

export async function deleteAccount(id: number): Promise<AccountActionResult> {
  return request<AccountActionResult>(`/api/accounts/${id}`, {
    method: "DELETE",
  })
}

export async function updateAccountRole(
  id: number,
  role: "admin" | "user" | "superadmin",
): Promise<AccountActionResult> {
  return request<AccountActionResult>(`/api/accounts/${id}/role`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ role }),
  })
}

export async function resetAccountPassword(
  id: number,
  newPassword: string,
): Promise<AccountActionResult> {
  return request<AccountActionResult>(`/api/accounts/${id}/password`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ newPassword }),
  })
}

/**
 * 用于登录页验证 token：成功返回 true，token 错误返回 false，
 * 网络错误等其他异常向上抛。改用 /api/auth/me，比 /api/status 语义更准。
 */
export async function verifyToken(): Promise<boolean> {
  try {
    await fetchMe()
    return true
  } catch (err) {
    if (err instanceof UnauthorizedError) return false
    throw err
  }
}
