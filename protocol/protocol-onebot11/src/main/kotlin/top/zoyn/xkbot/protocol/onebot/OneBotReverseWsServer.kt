package top.zoyn.xkbot.protocol.onebot

import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.server.websocket.WebSocketServerSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.event.EventBus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.seconds

/**
 * OneBot v11 反向 WebSocket 服务端。
 *
 * 等待上游（NapCat / Lagrange / go-cqhttp）反向连入；每条入站连接单独成为一条
 * [OneBotConnection]，独立握手 + 注册 Bot。
 *
 * - 鉴权: `Authorization: Bearer <token>` 或查询参数 `access_token=<token>`，与 [accessToken]
 *   不匹配立刻 close 1008
 * - selfId 来源: 优先读 `X-Self-ID` header（OneBot 反向 WS 标准）；缺失则发 `get_login_info`
 *   兜底
 * - 多连接: 同一服务端实例可同时接受多个上游连接（例如同一框架代理多个机器人账号）
 *
 * 设计点: [OneBotReverseWsServer] 自身实现 [OneBotConnection]，但其 [botFlow] 是把所有
 * 入站连接的 botFlow merge 起来。Adapter 拿到 Connected/Disconnected 后正常注册到
 * [top.zoyn.xkbot.core.bot.BotRegistry]，与正向连接同等待遇。
 */
internal class OneBotReverseWsServer(
    private val host: String,
    private val port: Int,
    private val path: String,
    private val accessToken: String,
    private val eventBus: EventBus,
    parentScope: CoroutineScope? = null,
    private val rateLimit: SendRateLimitOptions = SendRateLimitOptions.DISABLED,
    /** 消息发送结果观察者（Web 控制台计数）；null 不统计。 */
    private val sendObserver: SendObserver? = null,
    /** 框架级富字段发送观察者（聊天历史）；null 不记录。 */
    private val messageObserver: top.zoyn.xkbot.api.bot.MessageSendObserver? = null,
) : OneBotConnection {

    private val logger = LoggerFactory.getLogger(OneBotReverseWsServer::class.java)
    private val supervisor = SupervisorJob(parentScope?.coroutineContext?.get(Job))
    private val scope = (parentScope ?: CoroutineScope(supervisor + Dispatchers.IO))
    // 事件分派专用 dispatcher：所有入站会话共享，与 WS 读循环（scope/IO）隔离。
    // 避免阻塞型监听器饿死读循环，进而拖垮 echo 路由。详见 runIncomingLoop。
    private val eventDispatcher = OneBotDispatchers.newEventDispatcher(sessionLabel = "reverse:$host:$port$path")
    private val running = MutableStateFlow(false)
    private val connectionSeq = AtomicInteger()

    /** 最近一次入站握手得到的 selfId；无入站时为 null。 */
    @Volatile
    private var lastBotId: Long? = null

    /** 任意入站连接最近一次收到 heartbeat 的 epochMillis。多入站时取最新一次。 */
    @Volatile
    private var lastHeartbeatMs: Long = 0L

    /** 当前活跃入站连接数。 */
    @Volatile
    private var activeInboundCount: Int = 0

    // replay=4 让握手早于 OneBotAdapter 订阅时事件不丢；下游 register/unregister 操作是幂等的，
    // 后订阅者拿到陈旧 Connected/Disconnected 没问题
    private val mergedFlow = MutableSharedFlow<BotPresence>(replay = 4, extraBufferCapacity = 32)

    @Volatile
    private var engine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    override val sessionLabel: String = "reverse:$host:$port$path"
    override val botFlow: Flow<BotPresence> = mergedFlow.asSharedFlow()
    override val connectionType: ConnectionType = ConnectionType.REVERSE

    /** 反向 WS：监听端口已就绪即视为 connected，与是否有入站会话无关。 */
    override val isConnected: Boolean
        get() = engine != null && activeInboundCount > 0

    override val botId: Long?
        get() = lastBotId

    override val lastHeartbeatAtMs: Long
        get() = lastHeartbeatMs

    /**
     * 反向 WS 服务端不支持主动重连：物理连接由对端发起。
     *
     * 想触发对端重连可以关闭当前所有入站 session，但本实现选择保守：直接返回 false，让 Web
     * 控制台禁用按钮，避免误操作。
     */
    override suspend fun reconnect(): Boolean = false

    override suspend fun start() {
        if (!running.compareAndSet(expect = false, update = true)) return
        val server = embeddedServer(CIO, host = host, port = port) {
            install(WebSockets)
            routing {
                webSocket(path) {
                    handleSession(this)
                }
            }
        }
        engine = server
        // 非阻塞启动: CIO server 的 start(wait=false) 在内部协程跑，不阻塞调用方
        server.start(wait = false)
        logger.info("OneBot 反向 WS 服务已启动 host={} port={} path={}", host, port, path)
        if (accessToken.isEmpty() && !isLoopbackHost(host)) {
            logger.warn(
                "反向 WS 未配置 access-token 且绑定在非回环地址 {}：将拒绝所有匿名入站连接。" +
                    "请设置 protocol.onebot.reverse-ws.access-token，或把 host 改为 127.0.0.1 仅本地接入。",
                host,
            )
        }
    }

    override fun close() {
        running.value = false
        engine?.stop(gracePeriodMillis = 1000, timeoutMillis = 3000)
        engine = null
        if (supervisor.isActive) supervisor.cancel()
        OneBotDispatchers.closeQuietly(eventDispatcher)
    }

    private suspend fun handleSession(session: WebSocketServerSession) {
        // 鉴权
        if (!authorize(session)) {
            session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "access_token 不匹配"))
            return
        }
        val connId = connectionSeq.incrementAndGet()
        val label = "reverse#$connId@${session.call.request.local.remoteAddress}"
        logger.info("[{}] 反向 WS 入站连接已建立", label)

        val connection = ReverseConnection(
            session = session,
            sessionLabel = label,
            eventBus = eventBus,
            scope = scope,
            mergedFlow = mergedFlow,
            onSelfIdResolved = { lastBotId = it },
            onHeartbeat = { lastHeartbeatMs = System.currentTimeMillis() },
            rateLimit = rateLimit,
            eventDispatcher = eventDispatcher,
            sendObserver = sendObserver,
            messageObserver = messageObserver,
        )
        activeInboundCount++
        try {
            connection.run()
        } finally {
            activeInboundCount = (activeInboundCount - 1).coerceAtLeast(0)
        }
    }

    private fun authorize(session: WebSocketServerSession): Boolean {
        if (accessToken.isNotEmpty()) {
            val header = session.call.request.header("Authorization")
            val bearer = header?.removePrefix("Bearer ")?.trim()
            if (bearer == accessToken) return true
            val query = session.call.request.queryParameters["access_token"]
            return query == accessToken
        }
        // 空 token：仅当服务端绑定在本地回环地址时放行（本地开发便利）；
        // 绑定公网（0.0.0.0 等）时拒绝匿名连接，避免任何人连入控制机器人。
        if (isLoopbackHost(host)) return true
        logger.warn(
            "[{}] 拒绝匿名反向连接：未配置 access-token 且服务端绑定在非回环地址 {}；" +
                "公网部署务必设置 protocol.onebot.reverse-ws.access-token",
            session.call.request.local.remoteAddress, host,
        )
        return false
    }

    /** host 是否本地回环（127.0.0.0/8 或 ::1 或 localhost）。 */
    private fun isLoopbackHost(h: String): Boolean {
        val s = h.trim().removePrefix("[").substringBefore("]").substringBefore("%")
        return s == "localhost" || s == "::1" || s == "0:0:0:0:0:0:0:1" || s.startsWith("127.")
    }
}

/**
 * 单条反向 WS 入站连接。内部类，不实现 [OneBotConnection] 接口（lifecycle 由父 server 管理），
 * 但负责自己的握手 + 读循环 + 把 Bot presence 上推到父 server 的合并 flow。
 */
private class ReverseConnection(
    private val session: WebSocketServerSession,
    private val sessionLabel: String,
    private val eventBus: EventBus,
    private val scope: CoroutineScope,
    private val mergedFlow: MutableSharedFlow<BotPresence>,
    private val onSelfIdResolved: (Long) -> Unit = {},
    private val onHeartbeat: () -> Unit = {},
    private val rateLimit: SendRateLimitOptions = SendRateLimitOptions.DISABLED,
    private val eventDispatcher: kotlinx.coroutines.CoroutineDispatcher? = null,
    private val sendObserver: SendObserver? = null,
    private val messageObserver: top.zoyn.xkbot.api.bot.MessageSendObserver? = null,
) : OneBotActionSender {

    private val logger = LoggerFactory.getLogger(ReverseConnection::class.java)
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    private val seq = AtomicLong()

    private val currentBot = MutableStateFlow<Bot?>(null)
    // 每条入站连接（= 一个账号）独立限流；启用时 sender 包一层 RateLimitedActionSender（仅节流 send_*）。
    private val client: BotClient = OneBotBotClient(
        if (rateLimit.enabled) {
            RateLimitedActionSender(this, SendRateLimiter(rateLimit.perSecond, rateLimit.burst, sessionLabel))
        } else {
            this
        },
        sendObserver = sendObserver,
        selfIdProvider = { currentBot.value?.id ?: 0L },
        messageObserver = messageObserver,
    )

    suspend fun run() {
        // selfId 优先来自 header
        val headerSelfId = session.call.request.header("X-Self-ID")?.toLongOrNull()
        if (headerSelfId != null && headerSelfId != 0L) {
            val bot: Bot = OneBotBot(headerSelfId, client)
            currentBot.value = bot
            onSelfIdResolved(headerSelfId)
            mergedFlow.tryEmit(BotPresence.Connected(bot, sessionLabel))
            logger.info("[{}] 通过 X-Self-ID 完成握手 selfId={}", sessionLabel, headerSelfId)
        }

        val handshakeJob = if (headerSelfId == null || headerSelfId == 0L) {
            scope.launch {
                runCatching { performHandshakeViaAction() }
                    .onFailure { logger.warn("[{}] get_login_info 握手失败: {}", sessionLabel, it.message) }
            }
        } else null

        try {
            runIncomingLoop(
                session = session,
                sessionLabel = sessionLabel,
                eventBus = eventBus,
                botSupplier = { currentBot.value },
                pending = pending,
                scope = scope,
                logger = logger,
                json = json,
                onHeartbeat = onHeartbeat,
                eventDispatcher = eventDispatcher,
            )
        } finally {
            handshakeJob?.cancel()
            val lostId = currentBot.value?.id ?: 0L
            currentBot.value = null
            mergedFlow.tryEmit(BotPresence.Disconnected(lostId, sessionLabel))
            logger.info("[{}] 反向 WS 连接已关闭", sessionLabel)
        }
    }

    private suspend fun performHandshakeViaAction() {
        val resp = sendAction(GetLoginInfo) as? JsonObject
            ?: error("get_login_info 响应非 JsonObject")
        val data = resp["data"] as? JsonObject ?: error("get_login_info 响应缺少 data")
        val selfId = (data["user_id"] as? JsonPrimitive)?.content?.toLongOrNull()
            ?: error("get_login_info 响应缺少 user_id")
        val bot: Bot = OneBotBot(selfId, client)
        currentBot.value = bot
        onSelfIdResolved(selfId)
        mergedFlow.tryEmit(BotPresence.Connected(bot, sessionLabel))
        logger.info("[{}] 通过 get_login_info 完成握手 selfId={}", sessionLabel, selfId)
    }

    override suspend fun sendAction(action: OneBotAction<*>): JsonElement {
        val echo = "xkbot-rev-" + seq.incrementAndGet()
        val deferred = CompletableDeferred<JsonElement>()
        pending[echo] = deferred
        val body = buildJsonObject {
            put("action", action.action)
            put("params", action.params())
            put("echo", echo)
        }
        val text = body.toString()
        logger.debug("→ [{}] 发送动作 echo={} action={}", sessionLabel, echo, action.action)
        session.send(Frame.Text(text))
        return try {
            withTimeout(15.seconds) { deferred.await() }
        } finally {
            pending.remove(echo)
        }
    }
}
