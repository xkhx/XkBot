package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.core.bot.BotRegistry
import top.zoyn.xkbot.protocol.ProtocolAdapter

/**
 * OneBot v11 协议适配器。
 *
 * 管理多条 [OneBotConnection]（正向 WS 客户端 + 反向 WS 服务端等），每条连接独立握手。
 * Adapter 在 [start] 内启动协程订阅每条连接的 [OneBotConnection.botFlow]: 
 * - 收到 [BotPresence.Connected] → 注册到 [BotRegistry]，并 emit 到对外 [bots] Flow
 * - 收到 [BotPresence.Disconnected] → 从 [BotRegistry] 注销
 *
 * Bot id 冲突处理: 两条连接握手得到同一个 selfId（罕见，例如同时启用正向 + 反向 都连同一个
 * NapCat 实例），后到的连接会覆盖 [BotRegistry] 内的引用，并打 warn 日志。
 *
 * 通过 [addForwardWs] / [addReverseWs] 链式构建。
 */
public class OneBotAdapter(
    private val eventBus: EventBus,
    private val parentScope: CoroutineScope,
    private val botRegistry: BotRegistry,
) : ProtocolAdapter {

    private val logger = LoggerFactory.getLogger(OneBotAdapter::class.java)
    private val connections = mutableListOf<OneBotConnection>()
    private val botFlow = MutableSharedFlow<Bot>(replay = 0, extraBufferCapacity = 16)

    @Volatile
    private var started = false

    override val id: String = "onebot11"

    /** 添加一条正向 WS 客户端连接。链式 API。 */
    public fun addForwardWs(
        url: String,
        accessToken: String,
        rateLimit: SendRateLimitOptions = SendRateLimitOptions.DISABLED,
    ): OneBotAdapter {
        check(!started) { "OneBotAdapter 已启动，不能再添加连接" }
        connections += OneBotForwardWsClient(
            url = url,
            accessToken = accessToken,
            eventBus = eventBus,
            parentScope = parentScope,
            rateLimit = rateLimit,
        )
        return this
    }

    /** 添加一条反向 WS 服务端连接（监听端口）。链式 API。 */
    public fun addReverseWs(
        host: String,
        port: Int,
        path: String,
        accessToken: String,
        rateLimit: SendRateLimitOptions = SendRateLimitOptions.DISABLED,
    ): OneBotAdapter {
        check(!started) { "OneBotAdapter 已启动，不能再添加连接" }
        connections += OneBotReverseWsServer(
            host = host,
            port = port,
            path = path,
            accessToken = accessToken,
            eventBus = eventBus,
            parentScope = parentScope,
            rateLimit = rateLimit,
        )
        return this
    }

    override suspend fun start() {
        check(!started) { "OneBotAdapter 不能重复启动" }
        if (connections.isEmpty()) {
            logger.warn("OneBotAdapter 没有任何连接，框架不会与上游交互")
        }
        started = true
        // 先在 parentScope 上 spin up 监听协程，再 start 每条连接，避免连接握手早于订阅造成事件丢失
        for (conn in connections) {
            parentScope.launch { observePresence(conn) }
        }
        for (conn in connections) {
            conn.start()
        }
    }

    override suspend fun stop() {
        for (conn in connections) {
            try {
                conn.close()
            } catch (t: Throwable) {
                logger.warn("关闭连接失败 [{}]: {}", conn.sessionLabel, t.message)
            }
        }
        connections.clear()
        started = false
    }

    override fun bots(): Flow<Bot> = botFlow.asSharedFlow()

    /**
     * 列出当前所有连接（正向 + 反向）。
     *
     * 主要给 Web 控制台用：通过 [OneBotConnectionInfo] 暴露 sessionLabel / connectionType /
     * isConnected / botId / lastHeartbeatAtMs / canReconnect 等只读信息。
     */
    public fun connectionInfos(): List<OneBotConnectionInfo> = connections.map { conn ->
        OneBotConnectionInfo(
            sessionLabel = conn.sessionLabel,
            connectionType = conn.connectionType,
            isConnected = conn.isConnected,
            botId = conn.botId,
            lastHeartbeatAtMs = conn.lastHeartbeatAtMs,
            canReconnect = conn.connectionType == ConnectionType.FORWARD,
        )
    }

    /**
     * 根据 sessionLabel 主动重连。
     *
     * 反向 WS 服务端不支持重连（物理连接由对端发起），返回 [ReconnectResult.NotSupported]。
     */
    public suspend fun reconnect(sessionLabel: String): ReconnectResult {
        val conn = connections.find { it.sessionLabel == sessionLabel }
            ?: return ReconnectResult.NotFound
        if (conn.connectionType != ConnectionType.FORWARD) {
            return ReconnectResult.NotSupported
        }
        return try {
            val ok = conn.reconnect()
            if (ok) ReconnectResult.Success else ReconnectResult.NotSupported
        } catch (t: Throwable) {
            logger.warn("重连 {} 失败: {}", sessionLabel, t.message, t)
            ReconnectResult.Failed(t)
        }
    }

    private suspend fun observePresence(conn: OneBotConnection) {
        conn.botFlow.collect { presence ->
            when (presence) {
                is BotPresence.Connected -> {
                    val existing = botRegistry.get(presence.bot.id)
                    if (existing != null && existing !== presence.bot) {
                        logger.warn(
                            "Bot id 冲突: [{}] 上线时 BotRegistry 已存在同 id={} 的 bot，旧引用将被覆盖",
                            presence.sessionLabel, presence.bot.id,
                        )
                    }
                    botRegistry.register(presence.bot)
                    botFlow.tryEmit(presence.bot)
                    logger.info(
                        "Bot 上线 id={} platform={} via {}",
                        presence.bot.id, presence.bot.platform, presence.sessionLabel,
                    )
                }

                is BotPresence.Disconnected -> {
                    if (presence.botId != 0L) {
                        botRegistry.unregister(presence.botId)
                        logger.info(
                            "Bot 下线 id={} via {}",
                            presence.botId, presence.sessionLabel,
                        )
                    } else {
                        logger.debug("[{}] 握手未完成就断开", presence.sessionLabel)
                    }
                }
            }
        }
    }
}
