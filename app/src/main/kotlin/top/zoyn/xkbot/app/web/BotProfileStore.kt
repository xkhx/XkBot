package top.zoyn.xkbot.app.web

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.config.XkBotConfig
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * 持久化的连接配置（控制台管理）。
 *
 * - OneBot：`type` 为 `forward` / `reverse`，用 url 或 host/port/path
 * - QQ 官方 Bot：`type` 为 `qq-official`，用 [appId] / [clientSecret] 与接收方式
 *
 * [accessToken] 与 [clientSecret] 只保存在本文件中供创建连接使用，不进入 DTO、审计或日志。
 */
@Serializable
public data class BotProfileRecord(
    val id: String,
    val name: String,
    val type: String,
    val url: String = "",
    val host: String = "",
    val port: Int = 0,
    val path: String = "",
    val accessToken: String = "",
    // -- QQ 官方 Bot --
    val appId: String = "",
    val clientSecret: String = "",
    /** `websocket` 或 `webhook`。 */
    val receiveMode: String = "websocket",
    val webhookHost: String = "0.0.0.0",
    val webhookPort: Int = 0,
    val webhookPath: String = "/qqbot/callback",
    /** 订阅群成员事件（入群申请 / 进退群），需要平台权限。 */
    val memberEvents: Boolean = false,
    /** 订阅按钮互动事件。 */
    val interaction: Boolean = false,
    /** 允许在被动回复窗口过期后发主动消息。 */
    val allowActiveMessage: Boolean = false,
    /** 官方不支持的段是否降级为文本。 */
    val degradeUnsupported: Boolean = true,
    val apiBase: String = "https://api.bot.qq.com",
)

/** 持久化记录 → QQ 官方 Bot 运行期 profile。 */
public fun BotProfileRecord.toQqProfile(): top.zoyn.xkbot.protocol.qqbot.QqBotProfile {
    var intents = top.zoyn.xkbot.api.qqbot.QqPlatform.INTENT_GROUP_AND_C2C
    if (memberEvents) intents = intents or top.zoyn.xkbot.api.qqbot.QqPlatform.INTENT_GROUP_MEMBER
    if (interaction) intents = intents or top.zoyn.xkbot.api.qqbot.QqPlatform.INTENT_INTERACTION
    return top.zoyn.xkbot.protocol.qqbot.QqBotProfile(
        id = id,
        name = name,
        appId = appId,
        clientSecret = clientSecret,
        receiveMode = if (receiveMode == "webhook") {
            top.zoyn.xkbot.protocol.qqbot.QqReceiveMode.WEBHOOK
        } else {
            top.zoyn.xkbot.protocol.qqbot.QqReceiveMode.WEBSOCKET
        },
        intents = intents,
        webhookHost = webhookHost,
        webhookPort = webhookPort,
        webhookPath = webhookPath,
        allowActiveMessage = allowActiveMessage,
        degradeUnsupported = degradeUnsupported,
        apiBase = apiBase,
    )
}

@Serializable
private data class BotProfileFile(val profiles: List<BotProfileRecord> = emptyList())

/** 持久化记录 → 协议层运行期 profile。 */
public fun BotProfileRecord.toManagedProfile(): top.zoyn.xkbot.protocol.onebot.OneBotManagedProfile =
    if (type == "reverse") {
        top.zoyn.xkbot.protocol.onebot.OneBotManagedProfile.Reverse(
            id = id,
            name = name,
            host = host,
            port = port,
            path = path,
            accessToken = accessToken,
        )
    } else {
        top.zoyn.xkbot.protocol.onebot.OneBotManagedProfile.Forward(
            id = id,
            name = name,
            url = url,
            accessToken = accessToken,
        )
    }

/**
 * Bot 连接配置仓库。
 *
 * - 首次使用时若文件不存在，从主配置已启用的 forward-ws / reverse-ws 导入一次，随后以本文件为准
 * - 写入先写临时文件再原子替换，避免半写坏配置
 * - 所有方法由 [lock] 串行；运行期应用由调用方（[BotProfileManager]）负责
 */
public class BotProfileStore(
    private val file: Path,
    private val seedConfig: XkBotConfig,
) {

    private val logger = LoggerFactory.getLogger(BotProfileStore::class.java)
    private val lock = Any()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    public fun load(): List<BotProfileRecord> = synchronized(lock) {
        if (!Files.exists(file)) {
            val seeded = seedFromConfig()
            write(seeded)
            return seeded
        }
        val text = runCatching { Files.readString(file) }
            .getOrElse {
                logger.warn("读取 Bot 连接配置失败 {}: {}", file, it.message)
                return emptyList()
            }
        runCatching { json.decodeFromString<BotProfileFile>(text).profiles }
            .getOrElse {
                logger.warn("解析 Bot 连接配置失败 {}: {}（本次以空列表启动）", file, it.message)
                emptyList()
            }
    }

    public fun save(profiles: List<BotProfileRecord>) = synchronized(lock) {
        write(profiles)
    }

    /** 生成新的 profile id（与现有集合去重）。 */
    public fun newId(existing: Collection<String>): String {
        while (true) {
            val id = "bot-" + UUID.randomUUID().toString().take(8)
            if (existing.none { it == id }) return id
        }
    }

    private fun seedFromConfig(): List<BotProfileRecord> {
        val onebot = seedConfig.protocol.onebot
        val out = mutableListOf<BotProfileRecord>()
        if (onebot.forwardWs.enabled) {
            out += BotProfileRecord(
                id = "bot-default-forward",
                name = "默认正向连接",
                type = "forward",
                url = onebot.forwardWs.url,
                accessToken = onebot.forwardWs.accessToken,
            )
        }
        if (onebot.reverseWs.enabled) {
            out += BotProfileRecord(
                id = "bot-default-reverse",
                name = "默认反向连接",
                type = "reverse",
                host = onebot.reverseWs.host,
                port = onebot.reverseWs.port,
                path = onebot.reverseWs.path,
                accessToken = onebot.reverseWs.accessToken,
            )
        }
        logger.info("首次启用连接管理：已从主配置导入 {} 个连接配置", out.size)
        return out
    }

    private fun write(profiles: List<BotProfileRecord>) {
        val parent = file.toAbsolutePath().parent
        if (parent != null) Files.createDirectories(parent)
        val text = json.encodeToString(BotProfileFile(profiles))
        val tmp = file.resolveSibling("${file.fileName}.tmp")
        Files.writeString(tmp, text)
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
