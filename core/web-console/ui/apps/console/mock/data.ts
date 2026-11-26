/**
 * Mock 数据（仅开发期，vite --mode mock）。字段对齐 src/api/types.ts（= Kotlin DTO + API-CONTRACT）。
 * 内容参考 docs/web-ui-v2/preview-src/11-data / 12-data2 / 12b-overview-data；QQ 号、群号为虚构示例。
 * 状态保存在内存里，写操作会真实修改它（重启 dev server 复原）。
 */
import type {
  AccountDto, AuditEntry, BotInfo, BotProfile, ConfigDto, GroupDto, LogEvent, ManifestPlugin, NodeRowDto, InheritanceRowDto,
  OverviewBot, PermissionGroupDto, PluginDto, PluginFailure, RequestDto, Role, SessionDto,
} from "../src/api/types";

const now = Date.now();
const randi = (a: number, b: number) => Math.floor(a + Math.random() * (b - a + 1));
const pick = <T,>(arr: T[]): T => arr[Math.floor(Math.random() * arr.length)];
const pad2 = (n: number) => String(n).padStart(2, "0");

export const MOCK_PASSWORD = "xkbot-mock";
export const VERSION = "1.2.0";
export const BOOT_AT = now - (3 * 86400 + 7 * 3600 + 42 * 60) * 1000;

export interface MockAccount extends AccountDto { password: string }
export interface MockSession extends Omit<SessionDto, "isCurrent"> { token: string; accountId: number }
export interface Bucket { key: string; expireAt: number; windowMs: number }
export interface RuleMeta { name: string; plugin: string; scope: string; strategy: string; window: string; capacity: number; persistent: boolean }

export const db = {
  accounts: [
    { id: 1, username: "xingkong", role: "superadmin" as Role, createdAt: now - 90 * 864e5, lastLoginAt: now - 600e3, password: MOCK_PASSWORD },
    { id: 2, username: "mio", role: "admin" as Role, createdAt: now - 41 * 864e5, lastLoginAt: now - 2 * 864e5, password: MOCK_PASSWORD },
    { id: 3, username: "ops-bot", role: "user" as Role, createdAt: now - 12 * 864e5, lastLoginAt: now - 5 * 3600e3, password: MOCK_PASSWORD },
  ] as MockAccount[],
  sessions: [
    { id: 28, token: "seed-28", accountId: 1, createdAt: now - 3 * 864e5, lastUsedAt: now - 7 * 3600e3, userAgent: "Safari · iPhone", remoteAddr: "192.0.2.147" },
    { id: 19, token: "seed-19", accountId: 1, createdAt: now - 9 * 864e5, lastUsedAt: now - 5 * 864e5, userAgent: "Firefox 140 · Linux", remoteAddr: "203.0.113.9" },
  ] as MockSession[],
  sessionSeq: 40,
  accountSeq: 4,

  bots: [
    // 同一个反向监听器下同时接入两个账号（复现「多 Bot 只显示一个」）
    { id: 3000100001, platform: "onebot11", sessionLabel: "reverse#1@192.168.1.20:53012", connectionType: "reverse", connected: true, lastHeartbeatAgoMs: 2100, canReconnect: true,
      role: "inbound", listenerLabel: "reverse:0.0.0.0:8080:/onebot", profileId: "bot-reverse-01", remoteAddress: "192.168.1.20:53012" },
    { id: 3000100003, platform: "onebot11", sessionLabel: "reverse#2@192.168.1.21:41877", connectionType: "reverse", connected: true, lastHeartbeatAgoMs: 3400, canReconnect: true,
      role: "inbound", listenerLabel: "reverse:0.0.0.0:8080:/onebot", profileId: "bot-reverse-01", remoteAddress: "192.168.1.21:41877" },
    { id: 3000100002, platform: "onebot11", sessionLabel: "forward:ws://10.0.0.12:3001", connectionType: "forward", connected: false, lastHeartbeatAgoMs: null, canReconnect: true, role: "connection", profileId: "bot-test-01" },
    { id: 3000100004, platform: "onebot11", sessionLabel: "forward:ws://127.0.0.1:6700", connectionType: "forward", connected: true, lastHeartbeatAgoMs: 900, canReconnect: true, role: "connection", profileId: "bot-prod-01" },
    { id: 102030405, platform: "qq-official", sessionLabel: "qq:102030405", connectionType: "qq-ws", connected: true, lastHeartbeatAgoMs: 1500, canReconnect: true, role: "connection", profileId: "bot-qq-01" },
    // 已监听但还没有协议端连入的监听器
    { id: 0, platform: "", sessionLabel: "reverse:0.0.0.0:8081:/onebot", connectionType: "reverse", connected: false, lastHeartbeatAgoMs: null, canReconnect: false, role: "listener", profileId: "bot-reverse-02" },
  ] as BotInfo[],
  botProfiles: [
    { id: "bot-prod-01", name: "生产群机器人", type: "forward", url: "ws://127.0.0.1:6700", host: "", port: 0, path: "", tokenConfigured: true, connected: true, botId: 3000100004, lastHeartbeatAgoMs: 900, sessionLabel: "forward:ws://127.0.0.1:6700", canReconnect: true, sessions: 1, botIds: [3000100004] },
    { id: "bot-test-01", name: "测试机器人", type: "forward", url: "ws://10.0.0.12:3001", host: "", port: 0, path: "", tokenConfigured: false, connected: false, botId: 3000100002, lastHeartbeatAgoMs: null, sessionLabel: "forward:ws://10.0.0.12:3001", canReconnect: true, sessions: 0, botIds: [] },
    { id: "bot-reverse-01", name: "反向接入", type: "reverse", url: "", host: "0.0.0.0", port: 8080, path: "/onebot", tokenConfigured: true, connected: true, botId: 3000100001, lastHeartbeatAgoMs: 2100, sessionLabel: "reverse#1@192.168.1.20:53012", canReconnect: true, sessions: 2, botIds: [3000100001, 3000100003] },
    { id: "bot-reverse-02", name: "反向备用口", type: "reverse", url: "", host: "0.0.0.0", port: 8081, path: "/onebot", tokenConfigured: true, connected: false, botId: null, lastHeartbeatAgoMs: null, sessionLabel: "reverse:0.0.0.0:8081:/onebot", canReconnect: false, sessions: 0, botIds: [] },
    { id: "bot-qq-01", name: "官方 Bot", type: "qq-official", url: "", host: "", port: 0, path: "", tokenConfigured: false, connected: true, botId: 102030405, lastHeartbeatAgoMs: 1500, sessionLabel: "qq:102030405", canReconnect: true,
      appId: "102030405", receiveMode: "websocket", secretConfigured: true, webhookUrl: null, webhookHost: "0.0.0.0", webhookPort: 0, webhookPath: "/qqbot/callback",
      memberEvents: true, interaction: false, allowActiveMessage: false, degradeUnsupported: true, apiBase: "https://api.bot.qq.com" },
  ] as BotProfile[],
  botExtra: {
    3000100001: { nickname: "小星", app: "NapCat", appVersion: "4.8.2", protocolVersion: "v11", friendCount: 312, groupCount: 8, messagesIn: 12840, messagesOut: 3962, messagesFailed: 7, offlineSince: null as number | null },
    3000100002: { nickname: "小星·测试号", app: "Lagrange.OneBot", appVersion: "0.9.1", protocolVersion: "v11", friendCount: 26, groupCount: 3, messagesIn: 214, messagesOut: 51, messagesFailed: 0, offlineSince: now - 31 * 60e3 as number | null },
    3000100003: { nickname: "小月", app: "NapCat", appVersion: "4.8.2", protocolVersion: "v11", friendCount: 148, groupCount: 5, messagesIn: 4210, messagesOut: 1288, messagesFailed: 1, offlineSince: null as number | null },
    3000100004: { nickname: "小星·生产", app: "LLOneBot", appVersion: "3.31.0", protocolVersion: "v11", friendCount: 87, groupCount: 12, messagesIn: 9620, messagesOut: 2410, messagesFailed: 3, offlineSince: null as number | null },
    102030405: { nickname: "官方小助手", app: "QQ 官方 Bot", appVersion: "API v2", protocolVersion: "v2", friendCount: 0, groupCount: 3, messagesIn: 520, messagesOut: 480, messagesFailed: 2, offlineSince: null as number | null },
  } as Record<number, Omit<OverviewBot, "selfId" | "connected" | "sessionLabel" | "connectionType" | "canReconnect" | "lastHeartbeatAt">>,

  plugins: [
    { id: "signin", name: "每日签到", version: "2.3.1", description: "群签到、连签奖励与积分排行。", authors: ["xingkong"], depends: [], softDepends: ["wordbank"], permissions: ["signin.use", "signin.admin"],
      state: "enabled", file: "signin-2.3.1.jar", commands: ["签到", "积分", "排行"], resources: { command: 3, listener: 2, task: 1, service: 1, web: 6 }, pages: 2, error: null },
    { id: "wordbank", name: "词库问答", version: "1.8.0", description: "关键词 / 正则触发的自动回复词库，支持多回复随机。", authors: ["xingkong", "mio"], depends: [], softDepends: [], permissions: ["wordbank.use", "wordbank.edit"],
      state: "enabled", file: "wordbank-1.8.0.jar", commands: ["词库"], resources: { command: 1, listener: 1, service: 1, web: 3 }, pages: 1, error: null },
    { id: "groupguard", name: "群管助手", version: "0.9.4", description: "禁言、踢人、入群审核与违禁词，依赖词库提供违禁词匹配。", authors: ["mio"], depends: ["wordbank"], softDepends: [], permissions: ["groupguard.mute", "groupguard.kick", "groupguard.review"],
      state: "enabled", file: "groupguard-0.9.4.jar", commands: ["禁言", "踢", "审核"], resources: { command: 3, listener: 3 }, pages: 0, error: null },
    { id: "echo", name: "Echo 示例", version: "1.0.0", description: "框架自带示例插件：回显、帮助菜单与权限演示。", authors: ["xkbot"], depends: [], softDepends: [], permissions: ["echo.use", "echo.say"],
      state: "enabled", file: "echo-plugin-1.0.0.jar", commands: ["echo", "e"], resources: { command: 2 }, pages: 0, error: null },
    { id: "gacha", name: "抽卡模拟", version: "0.4.0", description: "十连抽卡与保底统计。", authors: ["kai"], depends: [], softDepends: ["signin"], permissions: ["gacha.use"],
      state: "failed", file: "gacha-0.4.0.jar", commands: [], resources: {}, pages: 0, error: "pools.conf 第 23 行缺少 rarity 字段" },
  ] as PluginDto[],
  failures: [{ id: "gacha", file: "gacha-0.4.0.jar", reason: "pools.conf 第 23 行缺少 rarity 字段", at: now - 26 * 60e3 }] as PluginFailure[],

  manifestRev: 42,
  manifest: [
    { id: "signin", name: "每日签到", version: "2.3.1",
      pages: [
        { id: "dashboard", title: "签到看板", icon: "calendar", kind: "schema", minRole: "user", navOrder: 0, keywords: ["签到", "统计", "积分"] },
        { id: "ranking", title: "积分排行", icon: "trophy", kind: "schema", minRole: "user", navOrder: 1, keywords: ["排行", "积分", "连签"] },
      ],
      widgets: [{ id: "today", title: "今日签到", size: "sm", minRole: "user", link: "/p/signin/dashboard" }] },
    { id: "wordbank", name: "词库问答", version: "1.8.0",
      pages: [{ id: "editor", title: "词库编辑器", icon: "book", kind: "custom", minRole: "admin", navOrder: 0, keywords: ["词库", "回复", "关键词"], entry: "/plugin-assets/wordbank/1.8.0/editor-4f2a9c.js", isolation: "shadow" }],
      widgets: [{ id: "hits", title: "词库命中", size: "sm", minRole: "user", link: "/p/wordbank/editor" }] },
  ] as ManifestPlugin[],

  groups: ([
    [700100001, "星空摸鱼总群", 1844, 2000], [700100002, "插件开发交流", 512, 1000], [700100003, "签到抽卡测试群", 37, 200],
    [700100004, "XkBot 用户反馈", 968, 1000], [700100005, "深夜电台", 211, 500], [700100006, "值班告警通知", 12, 200],
    [700100007, "二次元茶话会", 1499, 1500], [700100008, "学习打卡小组", 86, 200],
  ] as const).map(([groupId, groupName, memberCount, maxMemberCount]) => ({ botId: 3000100001, groupId, groupName, memberCount, maxMemberCount })) as GroupDto[],

  cooldownRules: [
    { name: "signin.daily", plugin: "signin", scope: "USER", strategy: "FIXED_WINDOW", window: "24h", capacity: 1, persistent: true },
    { name: "gacha.draw", plugin: "gacha", scope: "USER", strategy: "TOKEN_BUCKET", window: "1m", capacity: 3, persistent: false },
    { name: "echo.say", plugin: "echo", scope: "GROUP", strategy: "SLIDING_WINDOW", window: "10s", capacity: 5, persistent: false },
    { name: "wordbank.reply", plugin: "wordbank", scope: "GROUP", strategy: "FIXED_WINDOW", window: "30s", capacity: 1, persistent: false },
  ] as RuleMeta[],
  buckets: {
    "signin.daily": [{ key: "u:10001", expireAt: now + 52e6, windowMs: 864e5 }, { key: "u:10002", expireAt: now + 31e6, windowMs: 864e5 }, { key: "u:10003", expireAt: now + 7e6, windowMs: 864e5 }],
    "gacha.draw": [{ key: "u:10001", expireAt: now + 41e3, windowMs: 60e3 }, { key: "u:10007", expireAt: now + 12e3, windowMs: 60e3 }],
    "echo.say": [{ key: "g:700100003", expireAt: now + 6e3, windowMs: 10e3 }],
    "wordbank.reply": [{ key: "g:700100001", expireAt: now + 21e3, windowMs: 30e3 }, { key: "g:700100002", expireAt: now + 9e3, windowMs: 30e3 }],
  } as Record<string, Bucket[]>,
  requests: [
    { id: "flag-r1", kind: "group-add", botId: 3000100001, userId: 10431, nickname: "路过的猫", groupId: 700100001, groupName: "星空摸鱼总群", comment: "从 B 站视频找来的，想用签到", at: now - 4 * 60e3 },
    { id: "flag-r2", kind: "group-add", botId: 3000100001, userId: 10577, nickname: "Akane", groupId: 700100002, groupName: "插件开发交流", comment: "插件开发者，想交流 Tier 2 页面", at: now - 18 * 60e3 },
    { id: "flag-r3", kind: "group-invite", botId: 3000100001, userId: 10002, nickname: "阿柚", groupId: 700100099, groupName: "周末桌游局", comment: "", at: now - 52 * 60e3 },
    { id: "flag-r4", kind: "friend", botId: 3000100001, userId: 10988, nickname: "Kai", groupId: null, groupName: "", comment: "测试抽卡插件用", at: now - 2 * 3600e3 },
  ] as RequestDto[],

  lpGroups: [
    { name: "default", displayName: "default", weight: 0, builtin: true },
    { name: "qq.member", displayName: "群成员", weight: 1, builtin: true },
    { name: "qq.admin", displayName: "群管理", weight: 50, builtin: true },
    { name: "qq.owner", displayName: "群主", weight: 100, builtin: true },
    { name: "vip", displayName: "VIP", weight: 10, builtin: false },
  ] as PermissionGroupDto[],
  lpUserNodes: {
    10001: [
      { key: "groupguard.mute", value: true, contexts: { "qq-group": "700100001" } },
      { key: "groupguard.kick", value: true, contexts: { "qq-group": "700100001" }, expiry: now + 5 * 3600e3 },
      { key: "gacha.use", value: false, contexts: {}, expiry: now + 7 * 86400e3 },
      { key: "wordbank.edit", value: true, contexts: {} },
    ],
  } as Record<number, NodeRowDto[]>,
  lpUserParents: {
    10001: [
      { groupName: "vip", value: true, contexts: {}, expiry: now + 3 * 86400e3 },
    ],
  } as Record<number, InheritanceRowDto[]>,
  lpGroupNodes: {
    default: [{ key: "echo.use", value: true, contexts: {} }, { key: "echo.say", value: true, contexts: {} }, { key: "signin.use", value: true, contexts: {} }, { key: "wordbank.use", value: true, contexts: {} }],
    "qq.member": [],
    "qq.admin": [{ key: "signin.admin", value: true, contexts: {} }, { key: "groupguard.review", value: true, contexts: {} }],
    "qq.owner": [{ key: "*", value: true, contexts: {} }],
    vip: [{ key: "gacha.use", value: true, contexts: {} }],
  } as Record<string, NodeRowDto[]>,
  lpGroupParents: {
    vip: [{ groupName: "default", value: true, contexts: {} }],
    "qq.admin": [{ groupName: "qq.member", value: true, contexts: {} }],
    "qq.owner": [{ groupName: "qq.admin", value: true, contexts: {} }],
  } as Record<string, InheritanceRowDto[]>,

  security: { authFail24h: 7, bans24h: 1, lastEventAt: now - 95e3, ackAt: 0, plainHttp24h: 0, missingRealIp24h: 0, defaultToken: false, proxiedWithoutPublicUrl: false },
  audit: [] as AuditEntry[],
  auditSeq: 900,
  logs: [] as LogEvent[],
};

/* ---------------- 审计 ---------------- */
const seedAudit: Array<[number, string, string, string, boolean, string, string | null]> = [
  [8e3, "web", "plugin.reload", "plugin=signin", true, "已重载插件 signin v2.3.1（412 ms）", "xingkong"],
  [95e3, "web", "auth.fail", "/api/auth/login from 203.0.113.77", false, "Token 鉴权失败", null],
  [240e3, "web", "cooldown.reset-entry", "rule=gacha.draw key=u:10001", true, "已重置 1 个冷却桶", "mio"],
  [600e3, "web", "account.login", "user=xingkong from=198.51.100.24", true, "登录成功", "xingkong"],
  [1500e3, "console", "plugin.unload", "plugin=gacha", true, "已卸载插件 gacha", "console"],
  [3100e3, "web", "exec", "/help", true, "executed · 3 ms", "xingkong"],
  [5200e3, "web", "group.send", "bot=3000100001 group=700100001", true, "已发送测试消息", "mio"],
  [7400e3, "web", "account.password", "user=mio", true, "已重置账号 mio 的密码", "xingkong"],
  [86e5, "web", "auth.ban", "ip=203.0.113.77", false, "鉴权失败累计超阈值，已临时封禁该 IP", null],
];
db.audit = seedAudit.map(([a, source, type, target, ok, message, actor], i) => ({ id: 900 - i, timeMs: now - a, source, type, target, ok, message, actor }));

export function appendAudit(e: Omit<AuditEntry, "id" | "timeMs">): AuditEntry {
  const entry: AuditEntry = { id: ++db.auditSeq, timeMs: Date.now(), ...e };
  db.audit.unshift(entry);
  if (db.audit.length > 500) db.audit.length = 500;
  return entry;
}

/* ---------------- 日志生成器（模仿真实 logger 命名） ---------------- */
const gid = () => pick(db.groups).groupId;
const uid = () => 10001 + randi(0, 40);
const LOG_T: Array<[number, string, string, () => string]> = [
  [30, "INFO", "Command", () => `用户 ${uid()} 在群 ${gid()} 执行 /${pick(["签到", "抽卡", "help", "词库 查", "echo say 你好"])}（${randi(2, 14)} ms）`],
  [16, "INFO", "Plugin.signin", () => `用户 ${uid()} 签到成功，连签 ${randi(1, 40)} 天，+${randi(10, 24)} 分`],
  [12, "DEBUG", "OneBot", () => "← heartbeat interval=5000 status.online=true"],
  [10, "INFO", "Plugin.wordbank", () => `命中词条 #${randi(1, 6)} → 群 ${gid()}`],
  [6, "DEBUG", "EventBus", () => `GroupMessageEvent 派发完成：${randi(2, 6)} 个监听器，${(Math.random() * 3).toFixed(2)} ms`],
  [5, "INFO", "Permission.XkPerm", () => `用户 ${uid()} 权限缓存已刷新（${randi(3, 18)} 节点）`],
  [4, "WARN", "Cooldown", () => `用户 ${uid()} 触发冷却 gacha.draw，剩余 ${randi(5, 50)} 秒`],
  [3, "WARN", "OneBot", () => `发送速率接近上限（${(2 + Math.random() * 0.5).toFixed(1)}/s），已排队 ${randi(1, 4)} 条`],
  [2, "INFO", "Plugin.groupguard", () => `违禁词命中，已撤回群 ${gid()} 的 1 条消息`],
  [1, "ERROR", "OneBot", () => `发送群消息失败：retcode=1200，群 ${gid()} 消息被风控拦截`],
];
const LOG_W = LOG_T.reduce((a, t) => a + t[0], 0);
const clock = (t: number) => { const d = new Date(t); return `${pad2(d.getHours())}:${pad2(d.getMinutes())}:${pad2(d.getSeconds())}.${String(t % 1000).padStart(3, "0")}`; };

export function genLog(t = Date.now()): LogEvent {
  let r = Math.random() * LOG_W;
  let tpl = LOG_T[0];
  for (const x of LOG_T) { if ((r -= x[0]) <= 0) { tpl = x; break; } }
  return { time: clock(t), level: tpl[1], logger: tpl[2], thread: pick(["xk-dispatch-1", "xk-dispatch-2", "ws-io", "scheduler"]), message: tpl[3]() };
}
for (let i = 120; i > 0; i--) db.logs.push(genLog(now - i * 7000 - randi(0, 3000)));
db.logs.push({ time: clock(now - 5000), level: "WARN", logger: "OneBot", thread: "ws-io", message: "正向连接 forward:ws://10.0.0.12:3001 断开：Connection refused，30 秒后重试" });

export function pushLog(e: LogEvent) {
  db.logs.push(e);
  if (db.logs.length > 1000) db.logs.splice(0, db.logs.length - 1000);
}

/* ---------------- 主配置（敏感字段已打码） ---------------- */
export const config: ConfigDto = {
  database: { driver: "h2", url: "jdbc:h2:file:./data/xkbot", user: "xkbot", password: "**", pool: { maxSize: 10, idleTimeoutMillis: 600000 } },
  permission: { provider: "xkperm", superusers: [10001], insufficientMessage: "你没有权限执行该命令" },
  command: { prefixes: ["/", "#"] },
  serialization: { binary: "protobuf" },
  protocol: { onebot: {
    forwardWs: { enabled: true, url: "ws://10.0.0.12:3001", accessToken: "", botId: 3000100002 },
    reverseWs: { enabled: true, host: "127.0.0.1", port: 8080, path: "/onebot", accessToken: "nc***7f" },
    sendRateLimit: { enabled: true, perSecond: 2.5, burst: 5 },
  } },
  webConsole: { enabled: true, host: "127.0.0.1", port: 8090, adminToken: "Xk***Q9", allowRemote: false, enableLogStream: true, publicUrl: "https://bot.example.com", pluginIsolation: "shadow", entryCode: "", proxy: { trustedProxies: ["127.0.0.1", "::1"], clientIpHeader: "X-Real-IP" } },
  cooldowns: { "gacha.draw": { window: "1m", capacity: 3, persistent: false, strategy: "TOKEN_BUCKET" } },
};

export { randi, pick };
