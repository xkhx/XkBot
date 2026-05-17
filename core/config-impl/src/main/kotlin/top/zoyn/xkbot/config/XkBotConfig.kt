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
    val serialization: SerializationConfig = SerializationConfig(),
    val protocol: ProtocolConfig = ProtocolConfig(),
)

public data class DatabaseConfig(
    val driver: String = "h2",
    val url: String = "jdbc:h2:./data/xkbot;MODE=MYSQL",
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

public data class SerializationConfig(
    val binary: String = "json",
)

public data class ProtocolConfig(
    val onebot: OneBotConfig = OneBotConfig(),
)

public data class OneBotConfig(
    val forwardWs: ForwardWsConfig = ForwardWsConfig(),
    val reverseWs: ReverseWsConfig = ReverseWsConfig(),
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
