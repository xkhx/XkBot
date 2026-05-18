package top.zoyn.xkbot.protocol.onebot

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.headers
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.websocket.Frame
import io.ktor.websocket.readReason
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.BotLoginInfo
import top.zoyn.xkbot.api.bot.GroupMemberInfo
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.message.Message
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

/**
 * OneBot v11 正向 WebSocket 客户端。
 *
 * 第一版仅支持单连接、单 Bot：
 * - 连接 `ws://host:port?access_token=...`；access_token 同时通过 header 传递。
 * - 收消息：解析 JSON，按 echo 字段路由响应；其余作为事件转给 [OneBotEventDispatcher]。
 * - 发动作：[sendAction] 序列化为 `{action, params, echo}` 并 await 响应。
 * - 断线重连：指数退避 + 抖动，封顶 30 秒。
 */
public class OneBotForwardWsClient(
    private val url: String,
    private val accessToken: String,
    private val botId: Long,
    private val eventBus: EventBus,
    parentScope: CoroutineScope? = null,
) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(OneBotForwardWsClient::class.java)
    private val supervisor = SupervisorJob(parentScope?.coroutineContext?.get(Job))
    private val scope = (parentScope ?: CoroutineScope(supervisor + Dispatchers.IO))
    private val httpClient: HttpClient = HttpClient(CIO) { install(WebSockets) }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement>>()
    private val seq = AtomicLong()
    private val running = MutableStateFlow(false)

    public val client: BotClient = OneBotBotClient(this)
    public val bot: Bot = OneBotBot(botId, client)

    public suspend fun start() {
        if (running.value) return
        running.value = true
        scope.launch { runWithRetry() }
        // 等待首次连接
        // 这里不阻塞太久；连接失败由日志反馈。
        delay(100)
    }

    public override fun close() {
        running.value = false
        httpClient.close()
        if (supervisor.isActive) supervisor.cancel()
    }

    public suspend fun sendAction(action: OneBotAction<*>): JsonElement {
        val echo = "xkbot-" + seq.incrementAndGet()
        val deferred = CompletableDeferred<JsonElement>()
        pending[echo] = deferred
        val body = buildJsonObject {
            put("action", action.action)
            put("params", action.params())
            put("echo", echo)
        }
        val text = body.toString()
        logger.debug("→ OneBot 发送动作 echo={} action={} text={}", echo, action.action, text)
        sendRaw(text)
        return try {
            withTimeout(15.seconds) { deferred.await() }
        } finally {
            pending.remove(echo)
        }
    }

    private val outgoing = MutableStateFlow<String?>(null)

    private suspend fun sendRaw(text: String) {
        // 非常简化：靠 outgoing 状态 flow 把消息送到当前会话；连接未建立时直接抛错。
        val session = currentSession ?: error("OneBot WebSocket 尚未连接")
        session.send(Frame.Text(text))
    }

    @Volatile
    private var currentSession: io.ktor.websocket.WebSocketSession? = null

    private suspend fun runWithRetry() {
        var attempt = 0
        while (running.value && scope.isActive) {
            try {
                connectOnce()
                attempt = 0 // 成功后清零
            } catch (t: Throwable) {
                // 打 stack：这里有可能是 NoClassDefFoundError / ExceptionInInitializerError，
                // message 字段不足以定位根因。
                logger.warn("OneBot 连接失败 attempt={}", attempt, t)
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
            try {
                logger.info("OneBot 连接已建立 botId={}", botId)
                val dispatcher = OneBotEventDispatcher(bot, eventBus)
                for (frame in incoming) {
                    when (frame) {
                        is Frame.Text -> {
                            val text = frame.readText()
                            logger.debug("← OneBot 收到帧 text={}", text)
                            val element = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: continue
                            if (element !is JsonObject) continue
                            val echo = (element["echo"] as? JsonPrimitive)?.content
                            if (echo != null && pending.containsKey(echo)) {
                                logger.debug("← 路由响应到 pending echo={}", echo)
                                pending[echo]?.complete(element)
                            } else {
                                if (echo != null) {
                                    logger.warn(
                                        "收到带 echo 的帧但 pending 里没匹配项 echo={} pendingKeys={}",
                                        echo,
                                        pending.keys,
                                    )
                                }
                                // 关键：事件分派必须在独立协程里跑。
                                // 监听器内部可能再调 sendAction.await()，那条 await 必须靠
                                // 本 incoming 循环继续读后续 frame 才能完成；如果在循环里直接
                                // 同协程 dispatch，就会 self-deadlock 直到 15s 超时。
                                scope.launch { dispatcher.dispatch(element) }
                            }
                        }
                        is Frame.Close -> {
                            val reason = frame.readReason()
                            logger.warn(
                                "OneBot 服务器主动关闭连接 code={} message={}",
                                reason?.code,
                                reason?.message,
                            )
                        }
                        is Frame.Ping, is Frame.Pong -> {
                            // 由 Ktor 自动处理
                        }
                        else -> {
                            // 其他帧（Binary 等）忽略
                        }
                    }
                }
                // 循环退出后查 closeReason，便于排查"刚连上就掉"的场景
                val close = closeReason.await()
                logger.info(
                    "OneBot 连接关闭 code={} message={}",
                    close?.code,
                    close?.message,
                )
            } finally {
                currentSession = null
            }
        }
    }
}

private class OneBotBot(
    override val id: Long,
    override val client: BotClient,
) : Bot {
    override val platform: String = "onebot11"
}

private class OneBotBotClient(
    private val ws: OneBotForwardWsClient,
) : BotClient {
    private val logger = LoggerFactory.getLogger(OneBotBotClient::class.java)

    override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt {
        val resp = ws.sendAction(SendPrivateMsg(userId, message)) as? JsonObject
        warnIfFailed(resp, "send_private_msg user=$userId")
        return MessageReceipt(extractMessageId(resp))
    }

    override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt {
        val resp = ws.sendAction(SendGroupMsg(groupId, message)) as? JsonObject
        warnIfFailed(resp, "send_group_msg group=$groupId")
        return MessageReceipt(extractMessageId(resp))
    }

    override suspend fun deleteMessage(messageId: String) {
        val resp = ws.sendAction(DeleteMsg(messageId)) as? JsonObject
        warnIfFailed(resp, "delete_msg id=$messageId")
    }

    override suspend fun setGroupBan(groupId: Long, userId: Long, durationSeconds: Long) {
        val resp = ws.sendAction(SetGroupBan(groupId, userId, durationSeconds)) as? JsonObject
        warnIfFailed(resp, "set_group_ban group=$groupId user=$userId duration=$durationSeconds")
    }

    override suspend fun setGroupKick(groupId: Long, userId: Long, rejectAddRequest: Boolean) {
        val resp = ws.sendAction(SetGroupKick(groupId, userId, rejectAddRequest)) as? JsonObject
        warnIfFailed(resp, "set_group_kick group=$groupId user=$userId")
    }

    override suspend fun setGroupWholeBan(groupId: Long, enable: Boolean) {
        val resp = ws.sendAction(SetGroupWholeBan(groupId, enable)) as? JsonObject
        warnIfFailed(resp, "set_group_whole_ban group=$groupId enable=$enable")
    }

    override suspend fun handleFriendRequest(flag: String, approve: Boolean, remark: String?) {
        val resp = ws.sendAction(SetFriendAddRequest(flag, approve, remark)) as? JsonObject
        warnIfFailed(resp, "set_friend_add_request flag=$flag approve=$approve")
    }

    override suspend fun handleGroupRequest(
        flag: String,
        subType: String,
        approve: Boolean,
        reason: String?,
    ) {
        val resp = ws.sendAction(SetGroupAddRequest(flag, subType, approve, reason)) as? JsonObject
        warnIfFailed(resp, "set_group_add_request flag=$flag subType=$subType approve=$approve")
    }

    override suspend fun getLoginInfo(): BotLoginInfo {
        val resp = ws.sendAction(GetLoginInfo) as? JsonObject
            ?: throw IllegalStateException("OneBot get_login_info 响应非 JsonObject")
        warnIfFailed(resp, "get_login_info")
        val data = resp["data"] as? JsonObject
            ?: throw IllegalStateException("OneBot get_login_info 响应缺少 data")
        return BotLoginInfo(
            userId = (data["user_id"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
            nickname = (data["nickname"] as? JsonPrimitive)?.content.orEmpty(),
        )
    }

    override suspend fun getGroupMemberInfo(
        groupId: Long,
        userId: Long,
        noCache: Boolean,
    ): GroupMemberInfo? {
        val resp = ws.sendAction(GetGroupMemberInfo(groupId, userId, noCache)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_group_member_info group=$groupId user=$userId")
            return null
        }
        val data = resp?.get("data") as? JsonObject ?: return null
        return parseGroupMemberInfo(data)
    }

    override suspend fun getGroupMemberList(groupId: Long): List<GroupMemberInfo> {
        val resp = ws.sendAction(GetGroupMemberList(groupId)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_group_member_list group=$groupId")
            return emptyList()
        }
        val data = resp?.get("data") as? JsonArray ?: return emptyList()
        return data.mapNotNull { it as? JsonObject }.map(::parseGroupMemberInfo)
    }

    private fun parseGroupMemberInfo(data: JsonObject): GroupMemberInfo = GroupMemberInfo(
        groupId = (data["group_id"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
        userId = (data["user_id"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
        nickname = (data["nickname"] as? JsonPrimitive)?.content.orEmpty(),
        card = (data["card"] as? JsonPrimitive)?.content.orEmpty(),
        role = GroupMemberInfo.Role.fromRaw((data["role"] as? JsonPrimitive)?.content),
        joinTime = (data["join_time"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
        lastSentTime = (data["last_sent_time"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
        titleSpecial = (data["title"] as? JsonPrimitive)?.content.orEmpty(),
    )

    private fun isOk(resp: JsonObject?): Boolean {
        if (resp == null) return false
        val status = (resp["status"] as? JsonPrimitive)?.content ?: return false
        return status == "ok"
    }

    private fun warnIfFailed(resp: JsonObject?, ctx: String) {
        if (resp == null) return
        val status = (resp["status"] as? JsonPrimitive)?.content ?: return
        if (status == "ok") return
        // OneBot 协议失败响应里 retcode 表示错误码，wording 是对人友好的中文描述
        val retcode = (resp["retcode"] as? JsonPrimitive)?.content
        val message = (resp["message"] as? JsonPrimitive)?.content
        val wording = (resp["wording"] as? JsonPrimitive)?.content
        logger.warn(
            "OneBot 动作失败 {} status={} retcode={} message={} wording={}",
            ctx, status, retcode, message, wording,
        )
    }

    private fun extractMessageId(resp: JsonObject?): String? {
        val data = resp?.get("data") as? JsonObject ?: return null
        return (data["message_id"] as? JsonPrimitive)?.content
    }
}
