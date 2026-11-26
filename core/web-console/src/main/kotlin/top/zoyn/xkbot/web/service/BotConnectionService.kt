package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * Bot 连接重连结果 DTO。
 */
@Serializable
public data class BotReconnectResult(
    val ok: Boolean,
    val message: String,
)

@Serializable
public data class BotProfileDto(
    val id: String,
    val name: String,
    val type: String,
    val url: String = "",
    val host: String = "",
    val port: Int = 0,
    val path: String = "",
    val tokenConfigured: Boolean,
    val connected: Boolean,
    val botId: Long?,
    val lastHeartbeatAgoMs: Long?,
    val sessionLabel: String,
    val canReconnect: Boolean,
    // -- QQ 官方 Bot（其它类型保持默认值）--
    /** 机器人 AppID，仅 `qq-official` 有值。 */
    val appId: String = "",
    /** `websocket` / `webhook`，仅 `qq-official` 有值。 */
    val receiveMode: String = "",
    /** AppSecret 是否已设置；不返回内容本身。 */
    val secretConfigured: Boolean = false,
    /** Webhook 模式下需要填到管理端的回调地址。 */
    val webhookUrl: String? = null,
    val webhookHost: String = "",
    val webhookPort: Int = 0,
    val webhookPath: String = "",
    val memberEvents: Boolean = false,
    val interaction: Boolean = false,
    val allowActiveMessage: Boolean = false,
    val degradeUnsupported: Boolean = true,
    val apiBase: String = "",
    /** 该 profile 当前在线的会话数（反向监听可同时接多个上游账号）。 */
    val sessions: Int = 0,
    /** 这些会话对应的 botId（可能不止一个）；旧前端可继续只看 [botId]。 */
    val botIds: List<Long> = emptyList(),
)

@Serializable
public data class BotProfileRequest(
    val name: String,
    val type: String,
    val url: String = "",
    val host: String = "",
    val port: Int = 0,
    val path: String = "",
    /** null/空字符串表示保留已有凭据；创建时等同于未设置。 */
    val accessToken: String? = null,
    val clearAccessToken: Boolean = false,
    // -- QQ 官方 Bot --
    val appId: String = "",
    /** null/空字符串表示保留已有 AppSecret。 */
    val clientSecret: String? = null,
    val clearClientSecret: Boolean = false,
    val receiveMode: String = "websocket",
    val webhookHost: String = "0.0.0.0",
    val webhookPort: Int = 0,
    val webhookPath: String = "/qqbot/callback",
    val memberEvents: Boolean = false,
    val interaction: Boolean = false,
    val allowActiveMessage: Boolean = false,
    val degradeUnsupported: Boolean = true,
    val apiBase: String = "https://api.bot.qq.com",
)

/** 更新请求允许省略 token 字段，但 basic 字段仍必填；与创建共用同一 DTO。 */
@Serializable
public data class BotProfileActionResult(
    val ok: Boolean,
    val message: String,
    val profile: BotProfileDto? = null,
)

/**
 * Bot 连接服务：暴露物理连接状态、profile 增改删与主动重连能力。
 *
 * 由 [WebConsoleServer] 注入 lambda，避免直接依赖 protocol-onebot11 模块。
 */
public class BotConnectionService(
    private val listProvider: () -> List<BotInfo>,
    private val reconnectAction: (suspend (sessionLabel: String) -> BotReconnectResult)? = null,
    private val profileListProvider: (() -> List<BotProfileDto>)? = null,
    private val createProfileAction: (suspend (BotProfileRequest) -> BotProfileActionResult)? = null,
    private val updateProfileAction: (suspend (String, BotProfileRequest) -> BotProfileActionResult)? = null,
    private val deleteProfileAction: (suspend (String) -> BotProfileActionResult)? = null,
) {

    public fun list(): List<BotInfo> = listProvider()

    public val canReconnect: Boolean
        get() = reconnectAction != null

    public suspend fun reconnect(sessionLabel: String): BotReconnectResult =
        reconnectAction?.invoke(sessionLabel)
            ?: BotReconnectResult(false, "Web 控制台未启用重连操作")

    public fun profiles(): List<BotProfileDto> = profileListProvider?.invoke().orEmpty()

    public suspend fun createProfile(request: BotProfileRequest): BotProfileActionResult =
        createProfileAction?.invoke(request) ?: unavailableProfileAction()

    public suspend fun updateProfile(id: String, request: BotProfileRequest): BotProfileActionResult =
        updateProfileAction?.invoke(id, request) ?: unavailableProfileAction()

    public suspend fun deleteProfile(id: String): BotProfileActionResult =
        deleteProfileAction?.invoke(id) ?: unavailableProfileAction()

    private fun unavailableProfileAction() = BotProfileActionResult(false, "Bot 连接配置管理未启用")
}
