package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * 主配置只读快照 DTO，与 `XkBotConfig` 字段一一对应。
 *
 * 设计点：
 * - 不直接复用 `XkBotConfig`：`XkBotConfig` 走 Hoplite 解析 HOCON，没加 `@Serializable`
 *   注解；为了让它能跨 web 边界 JSON 序列化，单独写一份镜像 DTO，由
 *   [BootstrapMain.toConfigDto] 做转换
 * - 敏感字段（accessToken / adminToken / database.password）由调用方在转换期打码后传入；
 *   该层不感知"是否已脱敏"
 *
 * 修改 `XkBotConfig` 字段时，本镜像也要同步：缺字段会让 web 控制台展示不到新配置项；
 * 多余字段的反序列化由 `ignoreUnknownKeys = true` 保护。
 */
@Serializable
public data class ConfigDto(
    val database: DatabaseDto,
    val permission: PermissionDto,
    val command: CommandDto,
    val serialization: SerializationDto,
    val protocol: ProtocolDto,
    val webConsole: WebConsoleDto,
    val cooldowns: Map<String, CooldownOverrideDto>,
)

@Serializable
public data class DatabaseDto(
    val driver: String,
    val url: String,
    val user: String,
    val password: String,
    val pool: PoolDto,
)

@Serializable
public data class PoolDto(
    val maxSize: Int,
    val idleTimeoutMillis: Long,
)

@Serializable
public data class PermissionDto(
    val provider: String,
    val luckperms: LuckPermsDto,
    val insufficientMessage: String,
)

@Serializable
public data class LuckPermsDto(
    val storageMethod: String,
    val autoDownloadDeps: Boolean,
)

@Serializable
public data class CommandDto(
    val prefixes: List<String>,
)

@Serializable
public data class SerializationDto(
    val binary: String,
)

@Serializable
public data class ProtocolDto(
    val onebot: OneBotDto,
)

@Serializable
public data class OneBotDto(
    val forwardWs: ForwardWsDto,
    val reverseWs: ReverseWsDto,
    val sendRateLimit: SendRateLimitDto,
)

@Serializable
public data class ForwardWsDto(
    val enabled: Boolean,
    val url: String,
    val accessToken: String,
    val botId: Long,
)

@Serializable
public data class ReverseWsDto(
    val enabled: Boolean,
    val host: String,
    val port: Int,
    val path: String,
    val accessToken: String,
)

@Serializable
public data class SendRateLimitDto(
    val enabled: Boolean,
    val perSecond: Double,
    val burst: Int,
)

@Serializable
public data class WebConsoleDto(
    val enabled: Boolean,
    val host: String,
    val port: Int,
    val adminToken: String,
    val allowRemote: Boolean,
    val enableLogStream: Boolean,
    val publicUrl: String = "",
    val pluginIsolation: String = "shadow",
    /** 入口安全码（打码后）；空串 = 未启用。 */
    val entryCode: String = "",
    val proxy: WebConsoleProxyDto = WebConsoleProxyDto(),
)

@Serializable
public data class WebConsoleProxyDto(
    val trustedProxies: List<String> = emptyList(),
    val clientIpHeader: String = "X-Real-IP",
)

@Serializable
public data class CooldownOverrideDto(
    val window: String,
    val capacity: Int,
    val persistent: Boolean? = null,
    val strategy: String,
)

/**
 * 主配置只读视图服务。
 *
 * 由 [WebConsoleServer] 注入数据源 lambda，避免直接耦合 `XkBotConfig` / config-impl 模块。
 * 敏感字段在 lambda 内部打码后再传入。
 */
public class ConfigService(
    private val provider: () -> ConfigDto,
) {
    public fun snapshot(): ConfigDto = provider()
}

/**
 * 标记一个字段是否在 [ConfigDto] 中被脱敏过。
 *
 * 给前端使用：把哪些字段属于"敏感字段"硬编码到这里，避免每个字段加 metadata。
 * 字段路径用 `.` 分隔；前端拿到 [ConfigDto] 后按这张表渲染"已脱敏" badge。
 */
public object ConfigSensitiveFields {
    public val paths: Set<String> = setOf(
        "database.password",
        "protocol.onebot.forwardWs.accessToken",
        "protocol.onebot.reverseWs.accessToken",
        "webConsole.adminToken",
    )
}
