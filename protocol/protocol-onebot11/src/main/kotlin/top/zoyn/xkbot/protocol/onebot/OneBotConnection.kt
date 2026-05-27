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

    // ------------------------------------------------------------------
    // Web 控制台诊断信息（V1：read-only 状态查询 + 重连）
    // ------------------------------------------------------------------

    /** 连接物理类型（正向 / 反向）。反向 WS 服务端聚合所有入站连接，类型仍为 [ConnectionType.REVERSE]。 */
    val connectionType: ConnectionType

    /** 当前是否已建立物理连接（不一定握手完成）。 */
    val isConnected: Boolean

    /** 最近一次握手得到的 selfId；从未握手返回 null。断开后保留最后一次值，便于诊断。 */
    val botId: Long?

    /** 最近一次收到 heartbeat 元事件的 epochMillis；从未收到返回 0。 */
    val lastHeartbeatAtMs: Long

    /**
     * 主动重连。
     *
     * - 正向 WS: 关闭当前 session，让重试循环立刻拾起（attempt 不重置但 backoff 重新计时）
     * - 反向 WS 服务端: 不支持，由对端发起，返回 false
     * - 反向 WS 入站连接: 关闭当前 session，由对端的客户端自动重连（OneBot 标准行为）
     *
     * @return true 表示已发出重连指令；false 表示该连接类型不支持主动重连。
     */
    suspend fun reconnect(): Boolean = false
}

/** 连接物理类型。 */
public enum class ConnectionType {
    /** 主动连接上游的正向 WebSocket 客户端。 */
    FORWARD,

    /** 监听端口等待上游连入的反向 WebSocket 服务端 / 入站会话。 */
    REVERSE,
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

