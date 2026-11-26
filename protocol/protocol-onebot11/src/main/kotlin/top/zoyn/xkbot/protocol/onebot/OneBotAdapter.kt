package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.core.bot.BotRegistry
import top.zoyn.xkbot.protocol.ProtocolAdapter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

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
    /**
     * Bot 上线 / 下线回调（Web 控制台据此发布 `bot.state` 事件）。参数：(selfId, connected, sessionLabel)。
     * 握手未完成就断开（selfId=0）的不回调。回调内不应抛异常；抛出的异常仅打 warn。
     */
    private val onPresenceChanged: ((selfId: Long, connected: Boolean, sessionLabel: String) -> Unit)? = null,
    /** 消息发送结果观察者（Web 控制台「今日发 / 失败」计数）；对之后添加的所有连接生效。null 不统计。 */
    private val sendObserver: SendObserver? = null,
    /** profile 运行期新增连接时沿用启动配置的发送限流。 */
    private val managedRateLimit: SendRateLimitOptions = SendRateLimitOptions.DISABLED,
    /** 框架级富字段发送观察者（聊天历史）；对之后添加的所有连接生效。null 不记录。 */
    private val messageObserver: top.zoyn.xkbot.api.bot.MessageSendObserver? = null,
) : ProtocolAdapter {

    private data class ManagedConnection(val profile: OneBotManagedProfile, val connection: OneBotConnection)

    private val logger = LoggerFactory.getLogger(OneBotAdapter::class.java)
    private val connections = CopyOnWriteArrayList<OneBotConnection>()
    private val managedConnections = ConcurrentHashMap<String, ManagedConnection>()
    private val presenceJobs = ConcurrentHashMap<OneBotConnection, Job>()
    private val ownedBots = ConcurrentHashMap<OneBotConnection, ConcurrentHashMap<Long, Bot>>()
    private val lifecycleMutex = Mutex()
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
            sendObserver = sendObserver,
            messageObserver = messageObserver,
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
            sendObserver = sendObserver,
            messageObserver = messageObserver,
        )
        return this
    }

    /** 启动期添加由控制台管理的稳定 profile。 */
    public fun addManagedProfile(profile: OneBotManagedProfile): OneBotAdapter {
        check(!started) { "OneBotAdapter 已启动；运行期请使用 installManagedProfile" }
        validateProfile(profile)
        check(!managedConnections.containsKey(profile.id)) { "重复的 OneBot profile id: ${profile.id}" }
        val connection = createConnection(profile)
        managedConnections[profile.id] = ManagedConnection(profile, connection)
        connections += connection
        return this
    }

    /** 运行期新增 profile；若启动失败会移除并释放新连接。 */
    public suspend fun installManagedProfile(profile: OneBotManagedProfile) {
        validateProfile(profile)
        lifecycleMutex.withLock {
            check(started) { "OneBotAdapter 尚未启动" }
            check(!managedConnections.containsKey(profile.id)) { "OneBot profile 已存在: ${profile.id}" }
            val connection = createConnection(profile)
            val managed = ManagedConnection(profile, connection)
            managedConnections[profile.id] = managed
            connections += connection
            startPresenceObserver(connection)
            try {
                connection.start()
            } catch (t: Throwable) {
                managedConnections.remove(profile.id, managed)
                connections.remove(connection)
                presenceJobs.remove(connection)?.cancelAndJoin()
                runCatching { connection.close() }
                throw t
            }
        }
    }

    /** 原子替换 profile；新连接启动失败时尝试恢复旧配置。 */
    public suspend fun replaceManagedProfile(profile: OneBotManagedProfile) {
        validateProfile(profile)
        lifecycleMutex.withLock {
            check(started) { "OneBotAdapter 尚未启动" }
            val previous = managedConnections[profile.id] ?: error("找不到 OneBot profile: ${profile.id}")
            removeManagedConnection(previous)
            try {
                val connection = createConnection(profile)
                val replacement = ManagedConnection(profile, connection)
                managedConnections[profile.id] = replacement
                connections += connection
                startPresenceObserver(connection)
                try {
                    connection.start()
                } catch (t: Throwable) {
                    managedConnections.remove(profile.id, replacement)
                    connections.remove(connection)
                    presenceJobs.remove(connection)?.cancelAndJoin()
                    runCatching { connection.close() }
                    throw t
                }
            } catch (failure: Throwable) {
                try {
                    managedConnections[previous.profile.id] = previous
                    connections += previous.connection
                    startPresenceObserver(previous.connection)
                    previous.connection.start()
                } catch (restoreFailure: Throwable) {
                    failure.addSuppressed(restoreFailure)
                    logger.error("恢复 OneBot profile {} 失败", profile.id, restoreFailure)
                }
                throw failure
            }
        }
    }

    /** 删除管理 profile；反向 profile 的所有入站会话会随监听器一并关闭。 */
    public suspend fun removeManagedProfile(profileId: String): Boolean = lifecycleMutex.withLock {
        val managed = managedConnections.remove(profileId) ?: return@withLock false
        removeManagedConnection(managed)
        true
    }

    private suspend fun removeManagedConnection(managed: ManagedConnection) {
        val connection = managed.connection
        connections.remove(connection)
        presenceJobs.remove(connection)?.cancelAndJoin()
        runCatching { connection.close() }.onFailure {
            logger.warn("关闭 OneBot profile {} 失败: {}", managed.profile.id, it.message)
        }
        ownedBots.remove(connection)?.forEach { (id, bot) ->
            if (botRegistry.get(id) === bot) {
                botRegistry.unregister(id)
                notifyPresence(id, false, connection.sessionLabel)
            }
        }
    }

    private fun startPresenceObserver(connection: OneBotConnection) {
        presenceJobs[connection] = parentScope.launch { observePresence(connection) }
    }

    private fun createConnection(profile: OneBotManagedProfile): OneBotConnection = when (profile) {
        is OneBotManagedProfile.Forward -> OneBotForwardWsClient(
            url = profile.url,
            accessToken = profile.accessToken,
            eventBus = eventBus,
            parentScope = parentScope,
            rateLimit = managedRateLimit,
            sendObserver = sendObserver,
            messageObserver = messageObserver,
        )
        is OneBotManagedProfile.Reverse -> OneBotReverseWsServer(
            host = profile.host,
            port = profile.port,
            path = profile.path,
            accessToken = profile.accessToken,
            eventBus = eventBus,
            parentScope = parentScope,
            rateLimit = managedRateLimit,
            sendObserver = sendObserver,
            messageObserver = messageObserver,
        )
    }

    private fun validateProfile(profile: OneBotManagedProfile) {
        require(profile.id.isNotBlank()) { "profile id 不能为空" }
        require(profile.name.isNotBlank()) { "连接名称不能为空" }
        when (profile) {
            is OneBotManagedProfile.Forward -> require(
                profile.url.startsWith("ws://") || profile.url.startsWith("wss://"),
            ) { "正向 WS 地址必须以 ws:// 或 wss:// 开头" }
            is OneBotManagedProfile.Reverse -> {
                require(profile.host.isNotBlank()) { "反向 WS 监听 host 不能为空" }
                require(profile.port in 1..65535) { "反向 WS 监听端口必须为 1-65535" }
                require(profile.path.startsWith("/")) { "反向 WS path 必须以 / 开头" }
            }
        }
    }

    override suspend fun start() = lifecycleMutex.withLock {
        check(!started) { "OneBotAdapter 不能重复启动" }
        if (connections.isEmpty()) {
            logger.warn("OneBotAdapter 没有任何连接，框架不会与上游交互")
        }
        started = true
        // 先订阅所有连接，再启动连接，避免握手事件早于 collector 而丢失。
        for (conn in connections) startPresenceObserver(conn)
        try {
            for (conn in connections) conn.start()
        } catch (t: Throwable) {
            started = false
            for (conn in connections.toList()) disposeConnection(conn)
            connections.clear()
            managedConnections.clear()
            throw t
        }
    }

    override suspend fun stop() = lifecycleMutex.withLock {
        started = false
        for (conn in connections.toList()) disposeConnection(conn)
        connections.clear()
        managedConnections.clear()
    }

    private suspend fun disposeConnection(connection: OneBotConnection) {
        presenceJobs.remove(connection)?.cancelAndJoin()
        try {
            connection.close()
        } catch (t: Throwable) {
            logger.warn("关闭连接失败 [{}]: {}", connection.sessionLabel, t.message)
        }
        cleanupOwnedBots(connection)
    }

    private fun cleanupOwnedBots(connection: OneBotConnection) {
        ownedBots.remove(connection)?.forEach { (id, bot) ->
            if (botRegistry.get(id) === bot) {
                botRegistry.unregister(id)
                notifyPresence(id, false, connection.sessionLabel)
            }
        }
    }

    override fun bots(): Flow<Bot> = botFlow.asSharedFlow()

    /**
     * 列出当前所有连接（正向 + 反向）。
     *
     * 主要给 Web 控制台用：通过 [OneBotConnectionInfo] 暴露 sessionLabel / connectionType /
     * isConnected / botId / lastHeartbeatAtMs / canReconnect 等只读信息。
     */
    public fun connectionInfos(): List<OneBotConnectionInfo> = connections.flatMap { conn ->
        val profile = managedConnections.values.firstOrNull { it.connection === conn }?.profile
        val base = OneBotConnectionInfo(
            sessionLabel = conn.sessionLabel,
            connectionType = conn.connectionType,
            isConnected = conn.isConnected,
            botId = conn.botId,
            lastHeartbeatAtMs = conn.lastHeartbeatAtMs,
            canReconnect = conn.connectionType == ConnectionType.FORWARD,
            profileId = profile?.id,
            name = profile?.name,
            url = (profile as? OneBotManagedProfile.Forward)?.url,
            host = (profile as? OneBotManagedProfile.Reverse)?.host,
            port = (profile as? OneBotManagedProfile.Reverse)?.port,
            path = (profile as? OneBotManagedProfile.Reverse)?.path,
            tokenConfigured = profile?.accessToken?.isNotEmpty() == true,
        )
        if (conn !is OneBotReverseWsServer) return@flatMap listOf(base)

        // 反向监听器：一个端口可能同时接多个上游账号，按会话展开成多条连接。
        val inbound = conn.inboundSnapshots()
        if (inbound.isEmpty()) {
            // 端口已监听但还没有任何会话：给一条占位记录，前端显示「等待协议端接入」。
            return@flatMap listOf(
                base.copy(
                    role = OneBotConnectionInfo.ROLE_LISTENER,
                    isConnected = false,
                    botId = null,
                    canReconnect = false,
                ),
            )
        }
        inbound.map { session ->
            base.copy(
                sessionLabel = session.sessionLabel,
                role = OneBotConnectionInfo.ROLE_INBOUND,
                listenerLabel = conn.sessionLabel,
                remoteAddress = session.remoteAddress,
                botId = session.selfId,
                isConnected = true,
                canReconnect = true,
                lastHeartbeatAtMs = session.lastHeartbeatAtMs,
            )
        }
    }

    /**
     * 根据 sessionLabel 主动重连。
     *
     * - 正向连接：关闭当前 session 并立刻重连；
     * - 反向入站会话（`reverse#N@addr`）：关闭该条会话，由对端自动重连；
     * - 反向监听器本身：不支持（物理连接由对端发起）。
     */
    public suspend fun reconnect(sessionLabel: String): ReconnectResult = lifecycleMutex.withLock {
        val conn = connections.find { it.sessionLabel == sessionLabel }
        if (conn == null) {
            for (server in connections.filterIsInstance<OneBotReverseWsServer>()) {
                if (server.closeInbound(sessionLabel)) return@withLock ReconnectResult.Success
            }
            return@withLock ReconnectResult.NotFound
        }
        if (conn.connectionType != ConnectionType.FORWARD) {
            return@withLock ReconnectResult.NotSupported
        }
        try {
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
                    ownedBots.computeIfAbsent(conn) { ConcurrentHashMap() }[presence.bot.id] = presence.bot
                    botRegistry.register(presence.bot)
                    botFlow.tryEmit(presence.bot)
                    logger.info(
                        "Bot 上线 id={} platform={} via {}",
                        presence.bot.id, presence.bot.platform, presence.sessionLabel,
                    )
                    notifyPresence(presence.bot.id, true, presence.sessionLabel)
                }

                is BotPresence.Disconnected -> {
                    if (presence.botId != 0L) {
                        val owner = ownedBots[conn]?.remove(presence.botId)
                        if (owner != null && botRegistry.get(presence.botId) === owner) {
                            botRegistry.unregister(presence.botId)
                        }
                        logger.info(
                            "Bot 下线 id={} via {}",
                            presence.botId, presence.sessionLabel,
                        )
                        notifyPresence(presence.botId, false, presence.sessionLabel)
                    } else {
                        logger.debug("[{}] 握手未完成就断开", presence.sessionLabel)
                    }
                }
            }
        }
    }

    private fun notifyPresence(selfId: Long, connected: Boolean, sessionLabel: String) {
        val cb = onPresenceChanged ?: return
        try {
            cb(selfId, connected, sessionLabel)
        } catch (t: Throwable) {
            logger.warn("Bot 上下线回调异常 id={} connected={}: {}", selfId, connected, t.message)
        }
    }
}
