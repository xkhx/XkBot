package top.zoyn.xkbot.protocol.onebot

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/**
 * OneBot v11 正向 WebSocket 客户端。
 *
 * 实现 [OneBotConnection]: 
 * - 连接 `ws://host:port?access_token=...`；access_token 同时通过 header 传递
 * - 连接建立后异步发 `get_login_info` 拿 selfId，握手成功后通过 [botFlow] emit
 *   [BotPresence.Connected]，断开时 emit [BotPresence.Disconnected]
 * - 收消息: 解析 JSON，按 echo 字段路由响应；其余作为事件转给 [OneBotEventDispatcher]
 * - 发动作: [sendAction] 序列化为 `{action, params, echo}` 并 await 响应
 * - 断线重连: 指数退避 + 抖动，封顶 30 秒
 */
internal class OneBotForwardWsClient(
    private val url: String,
    private val accessToken: String,
    private val eventBus: EventBus,
    parentScope: CoroutineScope? = null,
    rateLimit: SendRateLimitOptions = SendRateLimitOptions.DISABLED,
    /** 消息发送结果观察者（Web 控制台计数）；null 不统计。 */
    sendObserver: SendObserver? = null,
    /** 框架级富字段发送观察者（聊天历史）；null 不记录。 */
    private val messageObserver: top.zoyn.xkbot.api.bot.MessageSendObserver? = null,
) : OneBotConnection, OneBotActionSender {

    private val logger = LoggerFactory.getLogger(OneBotForwardWsClient::class.java)
    private val supervisor = SupervisorJob(parentScope?.coroutineContext?.get(Job))
    private val scope = (parentScope ?: CoroutineScope(supervisor + Dispatchers.IO))
    // 事件分派专用 dispatcher：与 WS 读循环（scope/IO）隔离，避免阻塞型监听器（插件命令里
    // 的同步 HTTP / 长任务）饿死读循环，进而拖垮 echo 路由与整个 bot 响应。详见 runIncomingLoop。
    private val eventDispatcher = OneBotDispatchers.newEventDispatcher(sessionLabel = "forward:$url")
    private val httpClient: HttpClient = HttpClient(OkHttp) { install(WebSockets) }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    private val seq = AtomicLong()
    private val running = MutableStateFlow(false)

    /** 握手完成后填充；连接断开后清空。 */
    private val currentBot = MutableStateFlow<Bot?>(null)

    /** 最近一次握手过的 selfId，断开后保留供诊断（与 [currentBot] 不同：currentBot 在断开后置 null）。 */
    @Volatile
    private var lastBotId: Long? = null

    /** 最近一次收到 heartbeat 元事件的 epochMillis；从未收到为 0。 */
    @Volatile
    private var heartbeatAtMs: Long = 0L

    // replay=4 让握手早于 OneBotAdapter 订阅时事件不丢；下游 register/unregister 操作是幂等的，
    // 后订阅者拿到陈旧 Connected/Disconnected 没问题
    private val botPresenceFlow = MutableSharedFlow<BotPresence>(replay = 4, extraBufferCapacity = 8)

    /** 内部用: BotClient 通过它拿当前真实 ws 会话。 */
    @Volatile
    private var currentSession: WebSocketSession? = null

    /** 内部 BotClient 单例: 构造一次就复用，所有 sendAction 都走当前 [currentSession]。
     *  启用发送限流时，sender 包一层 [RateLimitedActionSender]（仅节流 send_* 动作）。 */
    private val client: BotClient = OneBotBotClient(
        if (rateLimit.enabled) {
            RateLimitedActionSender(this, SendRateLimiter(rateLimit.perSecond, rateLimit.burst, "forward:$url"))
        } else {
            this
        },
        sendObserver = sendObserver,
        selfIdProvider = { currentBot.value?.id ?: lastBotId ?: 0L },
        messageObserver = messageObserver,
    )

    override val sessionLabel: String = "forward:$url"
    override val botFlow: Flow<BotPresence> = botPresenceFlow.asSharedFlow()
    override val connectionType: ConnectionType = ConnectionType.FORWARD

    override val isConnected: Boolean
        get() = currentSession != null

    override val botId: Long?
        get() = lastBotId

    override val lastHeartbeatAtMs: Long
        get() = heartbeatAtMs

    override suspend fun reconnect(): Boolean {
        logger.info("[{}] Web 控制台触发重连，关闭当前 session 让重试循环拾起", sessionLabel)
        // 把当前 session 关掉；runWithRetry 的 try/catch 会捕获 Exception 然后走 backoff 重试
        currentSession?.close(CloseReason(CloseReason.Codes.NORMAL, "manual reconnect"))
        return true
    }

    override suspend fun start() {
        if (!running.compareAndSet(expect = false, update = true)) return
        scope.launch { runWithRetry() }
        // 等待首次连接尝试启动；不阻塞太久，连接失败由日志反馈
        delay(100)
    }

    override fun close() {
        running.value = false
        httpClient.close()
        if (supervisor.isActive) supervisor.cancel()
        OneBotDispatchers.closeQuietly(eventDispatcher)
    }

    override suspend fun sendAction(action: OneBotAction<*>): JsonElement {
        val echo = "xkbot-" + seq.incrementAndGet()
        val deferred = CompletableDeferred<JsonElement>()
        pending[echo] = deferred
        val body = buildJsonObject {
            put("action", action.action)
            put("params", action.params())
            put("echo", echo)
        }
        val text = body.toString()
        logger.debug("→ [{}] 发送动作 echo={} action={}", sessionLabel, echo, action.action)
        sendRaw(text)
        return try {
            withTimeout(15.seconds) { deferred.await() }
        } finally {
            pending.remove(echo)
        }
    }

    private suspend fun sendRaw(text: String) {
        val session = currentSession ?: error("OneBot WebSocket 尚未连接")
        session.send(Frame.Text(text))
    }

    private suspend fun runWithRetry() {
        var attempt = 0
        while (running.value && scope.isActive) {
            try {
                connectOnce()
                attempt = 0 // 成功后清零
            } catch (t: Throwable) {
                // 打 stack: 这里有可能是 NoClassDefFoundError / ExceptionInInitializerError，
                // message 字段不足以定位根因。
                logger.warn("[{}] 连接失败 attempt={}", sessionLabel, attempt, t)
            }
            if (!running.value) break
            val backoffMs = (1000L shl attempt.coerceAtMost(5)).coerceAtMost(30_000) +
                Random.nextLong(0, 1000)
            attempt++
            delay(backoffMs)
        }
    }

    private suspend fun connectOnce() {
        val urlBuilder = URLBuilder(url).apply {
            if (accessToken.isNotEmpty() && parameters["access_token"] == null) {
                parameters.append("access_token", accessToken)
            }
        }
        val finalUrl = urlBuilder.buildString()
        logger.info("连接 OneBot 正向 WebSocket: {}", finalUrl)
        httpClient.webSocket(
            urlString = finalUrl,
            request = {
                if (accessToken.isNotEmpty()) {
                    header(HttpHeaders.Authorization, "Bearer $accessToken")
                }
            },
        ) {
            currentSession = this
            // 启动握手协程: sendAction(GetLoginInfo) 依赖下面的 runIncomingLoop 路由响应，
            // 所以二者必须并行；不能在循环开始前同步 await。
            val handshakeJob = scope.launch {
                runCatching { performHandshake() }
                    .onFailure { logger.warn("[{}] 握手失败: {}", sessionLabel, it.message) }
            }
            try {
                logger.info("[{}] 连接已建立，等待握手", sessionLabel)
                runIncomingLoop(
                    session = this,
                    sessionLabel = sessionLabel,
                    eventBus = eventBus,
                    botSupplier = { currentBot.value },
                    pending = pending,
                    scope = scope,
                    logger = logger,
                    json = json,
                    onHeartbeat = { heartbeatAtMs = System.currentTimeMillis() },
                    eventDispatcher = eventDispatcher,
                )
                val close = closeReason.await()
                logger.info(
                    "[{}] 连接关闭 code={} message={}",
                    sessionLabel, close?.code, close?.message,
                )
            } finally {
                handshakeJob.cancel()
                currentSession = null
                val lostId = currentBot.value?.id ?: 0L
                currentBot.value = null
                botPresenceFlow.tryEmit(BotPresence.Disconnected(lostId, sessionLabel))
            }
        }
    }

    private suspend fun performHandshake() {
        val resp = sendAction(GetLoginInfo) as? JsonObject
            ?: error("get_login_info 响应非 JsonObject")
        val data = resp["data"] as? JsonObject ?: error("get_login_info 响应缺少 data")
        val selfId = (data["user_id"] as? JsonPrimitive)?.content?.toLongOrNull()
            ?: error("get_login_info 响应缺少 user_id")
        val bot: Bot = OneBotBot(selfId, client)
        currentBot.value = bot
        lastBotId = selfId
        botPresenceFlow.tryEmit(BotPresence.Connected(bot, sessionLabel))
        logger.info("[{}] 握手完成 selfId={}", sessionLabel, selfId)
    }
}
