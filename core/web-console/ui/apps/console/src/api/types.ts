/**
 * 后端 DTO 的 TS 镜像。
 * - 现有接口：以 core/web-console/src/main/kotlin/top/zoyn/xkbot/web/{route,service}/*.kt 的 @Serializable 类为准
 * - 新增 / 变化接口：以 docs/web-ui-v2/API-CONTRACT.md 为准（标 ★）
 * 时间戳一律 Unix 毫秒。后端字段只增不删，新增字段都有默认值，因此这里新增字段标为可选。
 */

export type Role = "user" | "admin" | "superadmin";

/** 业务结果：HTTP 200 + ok=false 表示失败（客户端统一转为 ApiError kind=business） */
export interface OkResult { ok: boolean; message?: string }

/* ---------------- 鉴权 / 账号 / 会话 ---------------- */
export interface LoginRequest { username: string; password: string }
export interface LoginResponse { ok: boolean; message: string; token: string }
export interface MeDto { id: number; username: string; role: Role; createdAt: number; lastLoginAt: number | null }
/** GET /api/auth/setup：是否需要首次初始化 */
export interface SetupStatusDto { required: boolean }
/** POST /api/auth/setup：安装码 + 第一个超级管理员；响应同 LoginResponse */
export interface SetupRequest { code: string; username: string; password: string }
export interface ChangePasswordRequest { oldPassword: string; newPassword: string }
export type AuthActionResult = OkResult;

export interface AccountDto { id: number; username: string; role: Role; createdAt: number; lastLoginAt: number | null }
export interface CreateAccountRequest { username: string; password: string; role?: Role }
export interface CreateAccountResponse { ok: boolean; message: string; account: AccountDto | null }
export interface UpdateRoleRequest { role: Role }
export interface ResetPasswordRequest { newPassword: string }
export type AccountActionResult = OkResult;

export interface SessionDto { id: number; createdAt: number; lastUsedAt: number; userAgent: string | null; remoteAddr: string | null; isCurrent: boolean }
export type RevokeSessionResult = OkResult;

/* ---------------- 状态 / Bot ---------------- */
export interface BotInfo {
  /** 握手得到的 selfId；从未握手为 0 */
  id: number;
  platform: string;
  sessionLabel: string;
  /** forward / reverse */
  connectionType: string;
  connected: boolean;
  lastHeartbeatAgoMs: number | null;
  /** 正向连接可主动重连；反向入站会话可断开（对端会重连） */
  canReconnect: boolean;
  /** connection（正向）/ listener（反向监听器，无会话）/ inbound（反向上游会话） */
  role?: BotRole;
  /** inbound 所属监听器的 sessionLabel */
  listenerLabel?: string | null;
  /** 该连接来自哪个管理 profile */
  profileId?: string | null;
  /** inbound 的对端地址 */
  remoteAddress?: string | null;
}
export type BotRole = "connection" | "listener" | "inbound";
export interface StatusDto { running: boolean; uptimeMs: number; version: string; bots: BotInfo[]; pluginsCount: number }
export type BotReconnectResult = OkResult;
export type BotProfileType = "forward" | "reverse" | "qq-official";
export type QqReceiveMode = "websocket" | "webhook";
export interface BotProfile {
  id: string; name: string; type: BotProfileType; url: string; host: string; port: number; path: string;
  tokenConfigured: boolean; connected: boolean; botId: number | null; lastHeartbeatAgoMs: number | null;
  sessionLabel: string; canReconnect: boolean;
  /** QQ 官方 Bot 专有字段（其它类型为空/默认值） */
  appId?: string; receiveMode?: QqReceiveMode; secretConfigured?: boolean; webhookUrl?: string | null;
  webhookHost?: string; webhookPort?: number; webhookPath?: string;
  memberEvents?: boolean; interaction?: boolean; allowActiveMessage?: boolean; degradeUnsupported?: boolean; apiBase?: string;
  /** 当前在线会话数（反向监听可同时接多个上游账号） */
  sessions?: number;
  /** 在线会话对应的 botId；旧字段 botId 只给第一个 */
  botIds?: number[];
}
export interface BotProfileRequest {
  name: string; type: BotProfileType; url?: string; host?: string; port?: number; path?: string;
  accessToken?: string; clearAccessToken?: boolean;
  /** QQ 官方 Bot */
  appId?: string; clientSecret?: string; clearClientSecret?: boolean; receiveMode?: QqReceiveMode;
  webhookHost?: string; webhookPort?: number; webhookPath?: string;
  memberEvents?: boolean; interaction?: boolean; allowActiveMessage?: boolean; degradeUnsupported?: boolean; apiBase?: string;
}
export interface BotProfileActionResult extends OkResult { profile: BotProfile | null }

/* ---------------- 插件 ---------------- */
export type PluginState = "enabled" | "unloaded" | "failed" | "reloading";
export type ResourceKind = "command" | "listener" | "task" | "service" | "web" | "other";
export interface PluginDto {
  id: string;
  name: string;
  version: string;
  description: string;
  authors: string[];
  depends: string[];
  softDepends: string[];
  permissions: string[];
  /** ★ 以下为契约 §6 新增字段 */
  state?: PluginState;
  file?: string;
  commands?: string[];
  resources?: Partial<Record<ResourceKind, number>>;
  pages?: number;
  error?: string | null;
  /** ★ 是否声明了可在控制台编辑的 @Config 配置（仅已加载插件为 true） */
  hasConfig?: boolean;
}
export interface PluginActionResult { ok: boolean; message: string }
/** ★ GET /api/plugins/failures */
export interface PluginFailure { id: string | null; file: string; reason: string; at: number }

/* ---------------- 统计 ---------------- */
export interface CommandStatItem { command: string; count: number; lastExecutedAtMs: number }
export interface LatencyStats { avgMs: number; p95Ms: number; maxMs: number; sampleCount: number }
export interface CommandStatsDto { totalCount: number; items: CommandStatItem[]; latency: LatencyStats | null }

/* ---------------- 配置（主配置只读镜像，敏感字段已打码） ---------------- */
export interface ConfigDto {
  database: { driver: string; url: string; user: string; password: string; pool: { maxSize: number; idleTimeoutMillis: number } };
  permission: { provider: string; superusers: number[]; insufficientMessage: string };
  command: { prefixes: string[] };
  serialization: { binary: string };
  protocol: {
    onebot: {
      forwardWs: { enabled: boolean; url: string; accessToken: string; botId: number };
      reverseWs: { enabled: boolean; host: string; port: number; path: string; accessToken: string };
      sendRateLimit: { enabled: boolean; perSecond: number; burst: number };
    };
  };
  webConsole: {
    enabled: boolean; host: string; port: number; adminToken: string; allowRemote: boolean; enableLogStream: boolean;
    publicUrl: string; pluginIsolation: string; entryCode: string; proxy: { trustedProxies: string[]; clientIpHeader: string };
  };
  cooldowns: Record<string, { window: string; capacity: number; persistent: boolean | null; strategy: string }>;
}

/* ---------------- 冷却 ---------------- */
export interface CooldownEntryDto { keyEncoded: string; remainMillis: number }
export interface CooldownRuleDto {
  name: string; activeEntries: CooldownEntryDto[];
  /** ★ 规则元信息（后端拿不到时为空串 / 0 / null） */
  scope?: string; strategy?: string; windowMs?: number; window?: string; capacity?: number; persistent?: boolean; plugin?: string | null;
}
export type CooldownActionResult = OkResult;
export interface ResetCooldownEntryRequest { rule: string; keyEncoded: string }
export interface ResetCooldownRuleRequest { rule: string }

/* ---------------- 群组 ---------------- */
export interface GroupDto { botId: number; groupId: number; groupName: string; memberCount: number; maxMemberCount: number }
export interface GroupListResult { ok: boolean; message: string; groups: GroupDto[] }
export interface SendGroupMessageRequest { text: string }
export interface SendGroupMessageResult { ok: boolean; message: string; messageId: string | null }

/* ---------------- 命令执行 ---------------- */
export interface ExecCommandRequest { payload: string }
export type ExecStatus = "executed" | "not_matched" | "cooling" | "failed";
export interface ExecCommandResult { status: ExecStatus; exitCode: number | null; remainMillis: number | null; errorMessage: string | null; output: string[]; elapsedMs: number }

/* ---------------- 审计 / 日志 ---------------- */
export interface AuditEntry {
  id: number; timeMs: number; source: string; type: string; target: string; ok: boolean; message: string;
  /** ★ 契约 §2：Web 写操作为账号名，控制台为 "console"，系统事件为 null */
  actor?: string | null;
}
export interface AuditQuery { limit?: number; offset?: number; type?: string; q?: string; source?: "memory" | "persistent" }

export interface LogEvent { time: string; level: string; logger: string; message: string; thread: string }

/* ---------------- 权限（内置 xkperm） ---------------- */
export interface PermissionStatusDto { provider: string; available: boolean }
/** contexts 只会出现 {"qq-group": "<群号>"} 或空对象（= 全局）；expiry 为到期毫秒，null = 永久 */
export interface NodeRowDto {
  key: string
  value: boolean
  contexts: Record<string, string>
  expiry?: number | null
}
export interface InheritanceRowDto {
  groupName: string
  value: boolean
  contexts: Record<string, string>
  /** 到期时刻（Unix 毫秒）；缺省或 null 表示永久 */
  expiry?: number | null
}
export interface PermissionGroupDto { name: string; displayName: string; weight: number; builtin: boolean }
export interface PermissionActionResult { ok: boolean; message: string }
/** value：TRUE / FALSE / UNDEFINED（= unset）；expiry 为到期毫秒，null/缺省 = 永久 */
export interface SetNodeRequest {
  node: string
  value: "TRUE" | "FALSE" | "UNDEFINED"
  contexts?: Record<string, string>
  expiry?: number | null
}
export interface SetInheritanceRequest {
  parent: string
  add: boolean
  contexts?: Record<string, string>
  expiry?: number | null
}
export interface CreateGroupRequest { name: string; displayName?: string | null; weight?: number | null }
export interface UpdateGroupRequest { displayName?: string | null; weight?: number | null }
/** 判定解释请求：role 取 owner / admin / member */
export interface CheckRequest { qq: number; groupId?: number | null; role?: string | null; node: string }
export interface CheckCandidateDto {
  layer: string
  holder: string
  scope: string
  pattern: string
  value: boolean
  distance: number
  via: string[]
}
export interface CheckResultDto {
  node: string
  /** provider 的原始三态：TRUE / FALSE / UNDEFINED */
  result: string
  /** 结合插件声明默认值后的最终结果（页面只看这个） */
  finalAllowed: boolean
  superuser: boolean
  decidedBy?: CheckCandidateDto | null
  candidates: CheckCandidateDto[]
}

/* ---------------- ★ 总览 GET /api/overview（契约 §4） ---------------- */
export type Severity = "danger" | "warn" | "info";
export type AttentionActionKind = "navigate" | "bot.reconnect" | "plugin.load" | "plugin.reload" | "security.ack";
export interface AttentionAction { label: string; kind: AttentionActionKind; to?: string; target?: string; primary?: boolean }
export interface AttentionItem { id: string; rule: string; severity: Severity; title: string; detail: string; actions: AttentionAction[] }
export interface OverviewCheck { id: string; rule: string; threshold: string; value: string; triggered: boolean }
export interface OverviewBot {
  selfId: number; nickname: string; connected: boolean; sessionLabel: string; connectionType: string; canReconnect: boolean;
  app: string; appVersion: string; protocolVersion: string; friendCount: number; groupCount: number;
  lastHeartbeatAt: number | null; offlineSince: number | null; messagesIn: number; messagesOut: number; messagesFailed: number;
  /** 与 /api/bots 一致：connection / listener / inbound */
  role?: BotRole; listenerLabel?: string | null; profileId?: string | null; remoteAddress?: string | null;
}
export interface OverviewDto {
  generatedAt: number;
  attention: AttentionItem[];
  checks: OverviewCheck[];
  bots: OverviewBot[];
  plugins: { enabled: number; total: number; loadFailed: PluginFailure[]; runtimeErrors1h: number };
  resources: { heapUsedMb: number; heapMaxMb: number; cpuPercent: number; threads: number; diskFreeGb: number };
  security: { authFail24h: number; bans24h: number; lastEventAt: number | null; ackAt: number; plainHttp24h: number; missingRealIp24h: number; defaultToken: boolean;
    /** ★ 最近一次鉴权失败的来源 IP */
    lastSourceIp?: string | null;
    /** 收到过带 X-Forwarded-For 的请求但未配置 web-console.public-url（Origin 退回与 Host 比对） */
    proxiedWithoutPublicUrl?: boolean };
  env: {
    version: string; kotlin: string; jdk: string; os: string; cpuCores: number; startedAt: number; db: string; poolActive: number; poolMax: number;
    dataDirMb: number; logsDirMb: number; publicUrl: string; listen: string; trustedProxies: string[]; clientIpHeader: string;
    /** ★ 访问链路（从外到内），由后端按配置推出 */
    proxyChain?: string[];
  };
  logs: { warn1h: number; error1h: number };
  requestsPending: number;
}

/* ---------------- ★ 申请 /api/requests（契约 §5） ---------------- */
export type RequestKind = "friend" | "group-add" | "group-invite";
export interface RequestDto { id: string; kind: RequestKind; botId: number; userId: number; nickname: string; groupId: number | null; groupName: string; comment: string; at: number }
export interface HandleRequestBody { approve: boolean; reason?: string; remark?: string }
export interface BatchRequestBody { ids: string[]; approve: boolean }
export interface BatchRequestResult { ok: boolean; done: number; failed: number; message: string }

/* ---------------- ★ 插件页面（契约 §7） ---------------- */
export type PageKind = "schema" | "custom";
export type Isolation = "shadow" | "iframe";
export interface ManifestPage { id: string; title: string; icon: string | null; kind: PageKind; minRole: Role; navOrder: number; keywords: string[]; entry?: string; isolation?: Isolation }
export interface ManifestWidget { id: string; title: string; size: "sm" | "md" | "lg"; minRole: Role; link?: string | null }
export interface ManifestPlugin { id: string; name: string; version: string; pages: ManifestPage[]; widgets: ManifestWidget[] }
export interface UiManifest { rev: number; isolation: Isolation; plugins: ManifestPlugin[] }

/** Schema v1（契约 §7.3）。节点结构由 P5 渲染器细化，这里只约束公共字段 */
export interface SchemaNode { type: string; id?: string; visibleFor?: Role; children?: SchemaNode[]; [k: string]: unknown }
export interface SchemaSource { name: string; query?: Record<string, string>; refreshSec?: number; topics?: string[] }
export interface PageSchema { schema: number; title: string; sources: SchemaSource[]; layout: SchemaNode }
export interface PluginActionResponse { ok: boolean; message: string; data: unknown; refresh: string[] }

export type ConfigFieldKind = "text" | "textarea" | "number" | "switch" | "select" | "list" | "json";
export interface PluginConfigField { key: string; label: string; help: string; kind: ConfigFieldKind; secret: boolean; nullable: boolean; options: string[]; value: unknown }
export interface PluginConfigFile { file: string; title: string; fields: PluginConfigField[] }
export interface PluginConfigDto { files: PluginConfigFile[] }
export interface PluginConfigSaveBody { file: string; values: Record<string, unknown> }
export interface PluginConfigSaveResult { ok: boolean; message: string; errors?: Record<string, string> }

/* ---------------- ★ 事件流 /ws/events（契约 §3） ---------------- */
export interface EventFrame<T = unknown> { topic: string; ts: number; data: T }
export interface EventPayloads {
  "audit.appended": AuditEntry;
  "ui.manifest.changed": { rev: number };
  "plugin.state": { id: string; state: PluginState; version?: string };
  "bot.state": { selfId: number; connected: boolean; sessionLabel: string };
  "requests.changed": { pending: number };
}
export type KnownTopic = keyof EventPayloads;

/* ---- 权限：用户主组 ---- */
/** GET /api/permissions/users/{qq}：primaryGroup 是用户全局加入的组里权重最高的一个，没有则为 default */
export interface PermissionUserDto { qq: number; primaryGroup: string | null }
