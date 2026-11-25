package top.zoyn.xkbot.protocol.qqbot

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot

/**
 * 官方 Webhook 接收服务。
 *
 * 处理三类请求：
 * 1. `op 13` 回调地址验证：用 `Bot Secret` 派生 ed25519 密钥，对 `event_ts + plain_token` 签名后返回
 * 2. 普通事件推送：先用 `X-Signature-Ed25519` + `X-Signature-Timestamp` 验签，失败返回 401
 * 3. 验签通过后立即返回 `{"op":12}` ACK，业务在后台协程里分发（官方要求尽快应答）
 *
 * 独立监听端口，不挂在 Web 控制台上，因此控制台关闭时 Webhook 仍可用；
 * 生产环境通常由 nginx 做 TLS 终止，官方要求对外必须是 HTTPS 且端口为 80/443/8080/8443。
 */
internal class QqWebhookServer(
    private val profile: QqBotProfile,
    private val dispatcher: QqEventDispatcher,
    private val bot: Bot,
    private val client: QqBotClient,
    private val scope: CoroutineScope,
    private val onPresence: (connected: Boolean, sessionLabel: String) -> Unit,
    private val logger: Logger = LoggerFactory.getLogger(QqWebhookServer::class.java),
) {
    private val appId: String = profile.appId
    private val sessionLabel: String = "qq-webhook:${profile.appId}"
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val keyPair: QqEd25519.KeyPair = QqEd25519.keyPairFromSecret(profile.clientSecret)

    private var server: EmbeddedServer<*, *>? = null

    /** 已处理过的推送 ID，用于抵消平台重推。 */
    private val seen = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 4096
    }

    public fun start() {
        if (server != null) return
        val engine = embeddedServer(CIO, port = profile.webhookPort, host = profile.webhookHost) {
            routing {
                post(profile.webhookPath) {
                    val timestamp = call.request.header("X-Signature-Timestamp")
                    val signature = call.request.header("X-Signature-Ed25519")
                    val body = call.receiveText()
                    val payload = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()

                    if (payload == null) {
                        call.respondText("bad request", status = HttpStatusCode.BadRequest)
                        return@post
                    }

                    // op 13：回调地址验证，不需要验签
                    if (payload.stringOrNull("op") == "13") {
                        val data = payload["d"] as? JsonObject
                        val plainToken = data?.stringOrNull("plain_token").orEmpty()
                        val eventTs = data?.stringOrNull("event_ts").orEmpty()
                        val signatureBytes = keyPair.sign((eventTs + plainToken).toByteArray(Charsets.UTF_8))
                        val response = buildJsonObject {
                            put("plain_token", plainToken)
                            put("signature", QqEd25519.toHex(signatureBytes))
                        }
                        logger.info("完成 Webhook 回调地址验证（appId={}）", appId)
                        call.respondText(response.toString(), ContentType.Application.Json, HttpStatusCode.OK)
                        return@post
                    }

                    if (!verify(timestamp, signature, body)) {
                        logger.warn("Webhook 验签失败，已拒绝（appId={}）", appId)
                        call.respondText("invalid signature", status = HttpStatusCode.Unauthorized)
                        return@post
                    }

                    // 先 ACK，业务异步处理
                    call.respondText("""{"op":12}""", ContentType.Application.Json, HttpStatusCode.OK)

                    val envelopeId = payload.stringOrNull("id")
                    if (envelopeId != null) {
                        synchronized(seen) {
                            if (seen.containsKey(envelopeId)) {
                                logger.debug("忽略重复推送：{}", envelopeId)
                                return@post
                            }
                            seen[envelopeId] = System.currentTimeMillis()
                        }
                    }
                    val type = payload.stringOrNull("t") ?: return@post
                    val data = payload["d"] as? JsonObject ?: JsonObject(emptyMap())
                    scope.launch {
                        runCatching { dispatcher.dispatch(type, envelopeId, data) }
                            .onFailure { logger.error("处理 Webhook 事件失败：{}", type, it) }
                    }
                }
            }
        }
        engine.start(wait = false)
        server = engine
        client.markConnected()
        onPresence(true, sessionLabel)
        logger.info(
            "QQ 官方 Bot Webhook 已启动：http://{}:{}{}（appId={}）",
            profile.webhookHost, profile.webhookPort, profile.webhookPath, appId,
        )
    }

    public fun stop() {
        server?.stop(gracePeriodMillis = 1_000, timeoutMillis = 5_000)
        server = null
        client.markDisconnected()
        onPresence(false, sessionLabel)
    }

    private fun verify(timestamp: String?, signature: String?, body: String): Boolean {
        if (timestamp.isNullOrEmpty() || signature.isNullOrEmpty()) return false
        val signatureBytes = QqEd25519.fromHex(signature) ?: return false
        val message = timestamp.toByteArray(Charsets.UTF_8) + body.toByteArray(Charsets.UTF_8)
        return QqEd25519.verify(keyPair.publicKey, message, signatureBytes)
    }
}
