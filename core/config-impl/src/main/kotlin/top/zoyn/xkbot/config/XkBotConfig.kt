package top.zoyn.xkbot.config

/**
 * 框架主配置（HOCON）。
 *
 * 字段对应 `PLAN.md` 第 7 节示例。
 */
public data class XkBotConfig(
    val database: DatabaseConfig = DatabaseConfig(),
    val permission: PermissionConfig = PermissionConfig(),
    val command: CommandConfig = CommandConfig(),
    val help: HelpConfig = HelpConfig(),
    val serialization: SerializationConfig = SerializationConfig(),
    val protocol: ProtocolConfig = ProtocolConfig(),
    val webConsole: WebConsoleConfig = WebConsoleConfig(),
    /**
     * 命名冷却规则覆盖: 
     * `<规则名> -> { window=..., capacity=..., persistent=..., strategy=... }`。
     *
     * 仅匹配 [top.zoyn.xkbot.api.command.cooldown.CooldownRuleSpec.name] 时生效；
     * 字段任意一项缺省即不覆盖该字段（保留代码声明的值）。
     *
     * 详见 [CooldownOverrideEntry] 的字段说明，以及 PLAN.md §6.5.7 配置覆盖。
     */
    val cooldowns: Map<String, CooldownOverrideEntry> = emptyMap(),
    /** 聊天记录（历史）服务配置。 */
    val history: HistoryConfig = HistoryConfig(),
)

/**
 * 聊天记录配置。
 *
 * 全局默认开启，但会话仍需显式 `/history enable` 才会采集——所以开启全局不会自动记录任何群。
 */
public data class HistoryConfig(
    val enabled: Boolean = true,
    val retentionDays: Int = 30,
    val tombstoneRetentionDays: Int = 90,
    val maxRowsTotal: Long = 2_000_000L,
    val recordOutgoing: Boolean = true,
    val queueCapacity: Int = 10_000,
    val batchSize: Int = 200,
    val flushIntervalMillis: Long = 250L,
    val enqueueTimeoutMillis: Long = 200L,
    val snapshotTimeoutMillis: Long = 5_000L,
    val shutdownTimeoutMillis: Long = 10_000L,
    val maxPageSize: Int = 500,
    val cursorTtlMillis: Long = 600_000L,
    /** 关键词检索允许的最大回溯天数：超过即拒绝，避免 CLOB 无界扫表。 */
    val keywordMaxLookbackDays: Int = 30,
)

public data class DatabaseConfig(
    val driver: String = "h2",
    val url: String = "jdbc:h2:./data/xkbot;MODE=MYSQL;CASE_INSENSITIVE_IDENTIFIERS=TRUE",
    val user: String = "",
    val password: String = "",
    val pool: PoolConfig = PoolConfig(),
)

public data class PoolConfig(
    val maxSize: Int = 10,
    val idleTimeoutMillis: Long = 30_000,
)

public data class PermissionConfig(
    val provider: String = "noop",
    val luckperms: LuckPermsConfig = LuckPermsConfig(),
    val insufficientMessage: String = "权限不足。",
)

public data class LuckPermsConfig(
    val storageMethod: String = "h2",
    val autoDownloadDeps: Boolean = true,
)

public data class CommandConfig(
    val prefixes: List<String> = listOf("/", "#"),
)

/**
 * `/help` 命令菜单渲染方式。
 *
 * @property render `"text"`（默认，纯文字）或 `"image"`（渲染成图片发送）。
 *  图片模式需要 image-render 模块就位 + 服务器有可用中文字体（否则渲染中文为方块）；
 *  渲染失败会自动回退文字，不会导致 `/help` 不可用。大小写不敏感，未知值按 text 处理。
 */
public data class HelpConfig(
    val render: String = "text",
)

public data class SerializationConfig(
    val binary: String = "json",
)

public data class ProtocolConfig(
    val onebot: OneBotConfig = OneBotConfig(),
)

public data class OneBotConfig(
    val forwardWs: ForwardWsConfig = ForwardWsConfig(),
    val reverseWs: ReverseWsConfig = ReverseWsConfig(),
    val sendRateLimit: SendRateLimitConfig = SendRateLimitConfig(),
)

/**
 * OneBot 消息发送限流（按账号独立的令牌桶）。
 *
 * 仅作用于 `send_*` 类动作（发送消息 / 合并转发），查询与管理动作不受影响。
 * 排队不丢弃：令牌不足时 [acquire] 会挂起等待，消息只是被延迟发出。
 *
 * 默认开启 + 温和值（每秒 5 条、突发 10 条），适用于多数场景；批量群发场景可调高，
 * 自家私服或测试可设 [enabled] = false 关闭。
 *
 * @property enabled 是否启用限流；false 时零开销直通
 * @property perSecond 每秒平均允许发送条数，必须 > 0
 * @property burst 允许的突发条数（令牌桶容量），至少 1
 */
public data class SendRateLimitConfig(
    val enabled: Boolean = true,
    val perSecond: Double = 5.0,
    val burst: Int = 10,
)

public data class ForwardWsConfig(
    val enabled: Boolean = false,
    val url: String = "ws://127.0.0.1:6700",
    val accessToken: String = "",
    /** 关联到的 Bot id（QQ 号）；0 表示从协议层握手得到。 */
    val botId: Long = 0L,
)

public data class ReverseWsConfig(
    val enabled: Boolean = false,
    val host: String = "0.0.0.0",
    val port: Int = 8080,
    val path: String = "/onebot",
    val accessToken: String = "",
)

/**
 * Web 控制台配置。
 *
 * 默认关闭、仅监听本地。公网访问推荐「HTTPS 反向代理 + CDN」：Ktor 保持监听 127.0.0.1，
 * 由同机反向代理终止 TLS，并在 [proxy] 里只信任本机代理地址。
 *
 * [ipAllowList] 已不再推荐使用（保留兼容，留空 = 不启用白名单，放行所有）。
 *
 * @property publicUrl 控制台对外地址（如 `https://bot.example.com`），可选；配置后用于 Origin 校验
 * @property pluginIsolation 插件自定义页面的隔离方式：`shadow`（默认）/ `iframe`（全局强制）
 * @property proxy 可信反向代理与真实客户端 IP 头配置
 * @property entryCode 入口安全码，可选；非空时浏览器需先访问 `/<entryCode>` 解锁（下发入口
 *   Cookie），未解锁的请求一律 404。只允许 `[A-Za-z0-9_-]{4,64}`，非法时按未启用处理。
 */
public data class WebConsoleConfig(
    val enabled: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = 8090,
    val adminToken: String = "change-me",
    val allowRemote: Boolean = false,
    val enableLogStream: Boolean = true,
    val ipAllowList: List<String> = emptyList(),
    val publicUrl: String = "",
    val pluginIsolation: String = "shadow",
    val entryCode: String = "",
    val proxy: WebConsoleProxyConfig = WebConsoleProxyConfig(),
)

/**
 * Web 控制台的反向代理配置。
 *
 * @property trustedProxies 可信代理的 IP 或 CIDR；只有 TCP 对端在列表内时才读取转发头。
 *  为空 = 不采信任何转发头（直接使用 TCP 对端地址）
 * @property clientIpHeader 承载真实客户端 IP 的请求头，默认 `X-Real-IP`；
 *  设为 `X-Forwarded-For` 时从右往左跳过可信地址取第一个不可信地址
 */
public data class WebConsoleProxyConfig(
    val trustedProxies: List<String> = emptyList(),
    val clientIpHeader: String = "X-Real-IP",
)

/**
 * 单条命名冷却规则的覆盖项。
 *
 * - [window]: HOCON 时长字面量，如 `"3s"` / `"500ms"` / `"5m"`；空串表示不覆盖。
 * - [capacity]: 窗口内容量，0 或负数表示不覆盖。
 * - [persistent]: 是否走 KV 持久化；null 表示不覆盖（HOCON 里写成省略字段或 `null`）。
 * - [strategy]: 策略名，`fixed_window` / `token_bucket` / `sliding_window`，大小写不敏感；空串表示不覆盖。
 *
 * 解析为 [top.zoyn.xkbot.api.command.cooldown.CooldownOverride] 的逻辑见
 * [top.zoyn.xkbot.config.CooldownOverrideMapper.toRuntime]。
 */
public data class CooldownOverrideEntry(
    val window: String = "",
    val capacity: Int = 0,
    val persistent: Boolean? = null,
    val strategy: String = "",
)
