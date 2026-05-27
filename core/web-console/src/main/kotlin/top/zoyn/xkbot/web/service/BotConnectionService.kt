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

/**
 * Bot 连接服务：暴露 OneBot 物理连接的列表查询与主动重连能力。
 *
 * 由 [WebConsoleServer] 注入 lambda，避免直接依赖 protocol-onebot11 模块。
 */
public class BotConnectionService(
    private val listProvider: () -> List<BotInfo>,
    private val reconnectAction: (suspend (sessionLabel: String) -> BotReconnectResult)? = null,
) {

    public fun list(): List<BotInfo> = listProvider()

    public val canReconnect: Boolean
        get() = reconnectAction != null

    public suspend fun reconnect(sessionLabel: String): BotReconnectResult =
        reconnectAction?.invoke(sessionLabel)
            ?: BotReconnectResult(false, "Web 控制台未启用重连操作")
}
