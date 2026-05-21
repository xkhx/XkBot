package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
import top.zoyn.xkbot.api.bot.Bot

/**
 * 单条 OneBot 物理连接的统一抽象。
 *
 * 实现: 
 * - [OneBotForwardWsClient]: 主动连接上游 ws；selfId 通过握手 `get_login_info` 拿
 * - 反向 WS 入站会话: 每条进来的连接对应一个内部实现；selfId 优先 `X-Self-ID` header，缺失再走 `get_login_info`
 *
 * 设计点: 
 * - [start] 启动连接（异步）；调用方需在自己的协程上下文里负责 lifecycle
 * - [botFlow] 在握手完成时 emit [BotPresence.Connected]，断开时 emit [BotPresence.Disconnected]，
 *   [OneBotAdapter] 据此同步 [top.zoyn.xkbot.core.bot.BotRegistry]
 * - [close] 主动关停；底层会话被关闭后 [botFlow] 也会发出 [BotPresence.Disconnected]
 *
 * 不暴露给框架外部（internal）。
 */
internal interface OneBotConnection : AutoCloseable {

    /** 用于诊断日志的标签，例如 `forward:ws://...` 或 `reverse:127.0.0.1:8080:abc`。 */
    val sessionLabel: String

    /** Bot 上线 / 下线流。冷流（[kotlinx.coroutines.flow.SharedFlow] 实现），无 replay。 */
    val botFlow: Flow<BotPresence>

    /** 启动连接。重复调用安全: 第二次起直接 ignore。 */
    suspend fun start()
}

/** [OneBotConnection.botFlow] 上的事件。 */
internal sealed interface BotPresence {

    /** 该连接握手完成，对应的 [Bot] 已可用。 */
    data class Connected(val bot: Bot, val sessionLabel: String) : BotPresence

    /**
     * 该连接断开。
     *
     * - [botId] 是握手时拿到的 selfId（0 表示握手未完成就掉了）
     * - [sessionLabel] 是断开的会话标签，方便日志区分
     */
    data class Disconnected(val botId: Long, val sessionLabel: String) : BotPresence
}

/**
 * OneBot 动作发送钩子。
 *
 * 让 [OneBotBotClient] 能与具体连接解耦: 正向 WS 与反向 WS 入站会话各自实现 [sendAction]，
 * 共用一份 BotClient 把 [BotClient][top.zoyn.xkbot.api.bot.BotClient] 调用翻译为 [OneBotAction]。
 */
internal fun interface OneBotActionSender {
    suspend fun sendAction(action: OneBotAction<*>): JsonElement
}
