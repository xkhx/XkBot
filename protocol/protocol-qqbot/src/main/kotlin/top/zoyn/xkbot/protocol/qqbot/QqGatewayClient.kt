package top.zoyn.xkbot.protocol.qqbot

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.qqbot.QqPlatform
import kotlin.random.Random

/**
 * 官方 WebSocket 网关客户端。
 *
 * 协议流程：`GET /gateway/bot` 取地址 → 连接 → 服务端 `op 10 Hello`（带心跳间隔）→
 * 发 `op 2 Identify`（带 intents）或 `op 6 Resume`（有会话时）→ 之后按间隔发 `op 1` 心跳。
 *
 * 断线、收到 `op 7` 时用 Resume 重连；`op 9`（会话无效）时丢弃会话重新 Identify。
 */
internal class QqGatewayClient(
    private val profile: QqBotProfile,
    private val auth: QqAuth,
    private val api: QqOpenApi,
    private val dispatcher: QqEventDispatcher,
    private val botClient: QqBotClient,
    private val http: HttpClient,
    private val scope: CoroutineScope,
    private val onPresence: (connected: Boolean, sessionLabel: String) -> Unit,
    private val logger: Logger = LoggerFactory.getLogger(QqGatewayClient::class.java),
) {
    private val appId: String = profile.appId
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val sessionLabel: String = "qq:$appId"

    private var job: Job? = null
    private var heartbeatJob: Job? = null

    @Volatile
    private var sessionId: String? = null

    @Volatile
    private var lastSeq: Long? = null

    @Volatile
    private var stopped: Boolean = false

    /** 启动连接循环。 */
    public fun start() {
        stopped = false
        job = scope.launch { runLoop() }
    }

    /** 停止并等待循环退出。 */
    public suspend fun stop() {
        stopped = true
        heartbeatJob?.cancelAndJoin()
        job?.cancelAndJoin()
        job = null
        botClient.markDisconnected()
    }

    /** 主动重连：放弃当前会话，立即重试。 */
    public suspend fun reconnect() {
        job?.cancelAndJoin()
        heartbeatJob?.cancelAndJoin()
        start()
    }

    private suspend fun runLoop() {
        var attempt = 0
        while (!stopped && scope.isActive) {
            try {
                connectOnce()
                attempt = 0
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 正常关停 / 主动重连：协程被取消，不当作连接异常
                break
            } catch (t: Throwable) {
                if (stopped) break
                logger.warn("QQ 官方 Bot 网关连接异常（{}）：{}", sessionLabel, t.message)
            } finally {
                heartbeatJob?.cancelAndJoin()
                heartbeatJob = null
                botClient.markDisconnected()
                onPresence(false, sessionLabel)
            }
            if (stopped) break
            val backoff = backoffMillis(attempt++)
            logger.info("QQ 官方 Bot {} 将在 {} ms 后重连（第 {} 次）", sessionLabel, backoff, attempt)
            delay(backoff)
        }
    }

    private suspend fun connectOnce() {
        val info = api.gatewayBot()
        val url = info.stringOrNull("url")
            ?: throw IllegalStateException("网关响应缺少 url 字段：$info")
        logger.info("连接 QQ 官方 Bot 网关：{}（{}）", url, sessionLabel)

        http.webSocket(url) {
            for (frame in incoming) {
                val text = when (frame) {
                    is Frame.Text -> frame.readText()
                    else -> continue
                }
                handleFrame(text, this)
            }
        }
    }

    private suspend fun handleFrame(text: String, session: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession) {
        val payload = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
        if (payload == null) {
            logger.debug("忽略非 JSON 网关帧：{}", text.take(200))
            return
        }
        val op = payload.stringOrNull("op")?.toIntOrNull()
        val seq = payload.stringOrNull("s")?.toLongOrNull()
        if (seq != null) lastSeq = seq

        when (op) {
            OP_HELLO -> {
                val interval = ((payload["d"] as? JsonObject)?.stringOrNull("heartbeat_interval")?.toLongOrNull()
                    ?: DEFAULT_HEARTBEAT_MS)
                sendHandshake(payload, session)
                startHeartbeat(interval, session)
            }
            OP_HEARTBEAT_ACK -> Unit
            OP_HEARTBEAT -> send(session, buildJsonObject { put("op", OP_HEARTBEAT); put("d", lastSeq) })
            OP_DISPATCH -> onDispatch(payload)
            OP_RECONNECT -> {
                logger.info("网关要求重连（{}）", sessionLabel)
                throw ReconnectRequested()
            }
            OP_INVALID_SESSION -> {
                logger.warn("网关会话无效，丢弃 session 重新 Identify（{}）", sessionLabel)
                sessionId = null
                lastSeq = null
            }
            else -> logger.debug("未处理的网关 opcode：{}", op)
        }
    }

    /** 有会话时优先 Resume，否则 Identify。 */
    private suspend fun sendHandshake(hello: JsonObject, session: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession) {
        val currentSession = sessionId
        val token = "QQBot ${auth.token()}"
        if (currentSession != null && lastSeq != null) {
            logger.info("恢复 QQ 官方 Bot 会话 {}", sessionLabel)
            send(
                session,
                buildJsonObject {
                    put("op", OP_RESUME)
                    putJsonObject("d") {
                        put("token", token)
                        put("session_id", currentSession)
                        put("seq", lastSeq!!)
                    }
                },
            )
            return
        }
        logger.info("QQ 官方 Bot Identify（intents={}）", profile.intents)
        send(
            session,
            buildJsonObject {
                put("op", OP_IDENTIFY)
                putJsonObject("d") {
                    put("token", token)
                    put("intents", profile.intents)
                    putJsonArray("shard") {
                        add(kotlinx.serialization.json.JsonPrimitive(0))
                        add(kotlinx.serialization.json.JsonPrimitive(1))
                    }
                    putJsonObject("properties") {
                        put("\$os", System.getProperty("os.name"))
                        put("\$browser", "xkbot")
                        put("\$device", "xkbot")
                    }
                }
            },
        )
    }

    private suspend fun onDispatch(payload: JsonObject) {
        val type = payload.stringOrNull("t") ?: return
        val data = payload["d"] as? JsonObject ?: JsonObject(emptyMap())
        val envelopeId = payload.stringOrNull("id")

        if (type == "READY") {
            sessionId = data.stringOrNull("session_id")
            val user = data["user"] as? JsonObject
            val selfOpenId = user?.stringOrNull("id")
            val username = user?.stringOrNull("username")
            if (selfOpenId != null) dispatcher.selfOpenId = selfOpenId
            botClient.markConnected(username)
            onPresence(true, sessionLabel)
            logger.info(
                "QQ 官方 Bot 就绪：{}（appId={} session={} selfOpenId={}）",
                username ?: appId, appId, sessionId, selfOpenId ?: "-",
            )
        }
        if (type == "RESUMED") {
            botClient.markConnected()
            onPresence(true, sessionLabel)
        }

        dispatcher.dispatch(type, envelopeId, data)
    }

    private fun startHeartbeat(intervalMs: Long, session: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            // 官方要求首次心跳前随机延迟一小段时间，避免大量连接同时打点
            delay(Random.nextLong(0, (intervalMs / 2).coerceAtLeast(1)))
            while (isActive) {
                runCatching {
                    send(session, buildJsonObject { put("op", OP_HEARTBEAT); put("d", lastSeq) })
                }.onFailure {
                    logger.debug("心跳发送失败：{}", it.message)
                    return@launch
                }
                delay(intervalMs)
            }
        }
    }

    private suspend fun send(
        session: io.ktor.client.plugins.websocket.DefaultClientWebSocketSession,
        payload: JsonObject,
    ) {
        session.send(Frame.Text(payload.toString()))
    }

    private fun backoffMillis(attempt: Int): Long {
        val base = (1L shl attempt.coerceAtMost(6)) * 1000L
        val capped = base.coerceAtMost(60_000L)
        return capped + Random.nextLong(0, 500)
    }

    /** 内部信号：网关要求重连。 */
    private class ReconnectRequested : RuntimeException("网关要求重连")

    private companion object {
        private const val OP_DISPATCH = 0
        private const val OP_HEARTBEAT = 1
        private const val OP_IDENTIFY = 2
        private const val OP_RESUME = 6
        private const val OP_RECONNECT = 7
        private const val OP_INVALID_SESSION = 9
        private const val OP_HELLO = 10
        private const val OP_HEARTBEAT_ACK = 11
        private const val DEFAULT_HEARTBEAT_MS = 45_000L

        /** 默认 intents：群与单聊事件。 */
        private val DEFAULT_INTENTS = QqPlatform.INTENT_GROUP_AND_C2C
    }
}
