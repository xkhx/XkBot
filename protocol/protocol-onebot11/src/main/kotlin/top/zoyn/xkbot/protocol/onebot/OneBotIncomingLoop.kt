package top.zoyn.xkbot.protocol.onebot

import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.readReason
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.Logger
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.event.EventBus
import java.util.concurrent.ConcurrentHashMap

/**
 * 共用 WebSocket 读循环: 正向 / 反向连接都能复用。
 *
 * 行为: 
 * - 收到带 `echo` 的帧 → 路由到 [pending] 里的 [CompletableDeferred]
 * - 收到 `post_type=meta_event` & `meta_event_type=heartbeat` 的帧 → 调用 [onHeartbeat]
 *   更新连接的最近心跳时间戳；事件本身仍交给 dispatcher（dispatcher 内部会再次 fast-path 丢弃）
 * - 其它事件帧 → 通过 `botSupplier()` 拿当前 [Bot]（握手前可能为 null，此时丢弃事件不分派）
 *   并在 [scope] 上独立协程里跑 [OneBotEventDispatcher.dispatch]
 *
 * 为什么事件分派要独立协程: 监听器内部可能再调 `sendAction.await()`，那条 await 必须靠
 * 本读循环继续读后续 frame 才能完成；如果在循环里直接同协程 dispatch，就会 self-deadlock。
 *
 * 当 [botSupplier] 返回 null（连接尚未握手完成）时，事件帧被丢弃 + warn 日志，避免事件流
 * 关联到 `id=0` 的 dummy bot，让监听器拿到错误的 sender。
 */
internal suspend fun runIncomingLoop(
    session: WebSocketSession,
    sessionLabel: String,
    eventBus: EventBus,
    botSupplier: () -> Bot?,
    pending: ConcurrentHashMap<String, CompletableDeferred<JsonElement>>,
    scope: CoroutineScope,
    logger: Logger,
    json: Json,
    onHeartbeat: () -> Unit = {},
) {
    for (frame in session.incoming) {
        when (frame) {
            is Frame.Text -> {
                val text = frame.readText()
                logger.debug("← [{}] 收到帧 text={}", sessionLabel, text)
                val element = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: continue
                if (element !is JsonObject) continue
                val echo = (element["echo"] as? JsonPrimitive)?.content
                if (echo != null && pending.containsKey(echo)) {
                    logger.debug("← [{}] 路由响应到 pending echo={}", sessionLabel, echo)
                    pending[echo]?.complete(element)
                } else {
                    if (echo != null) {
                        logger.warn(
                            "[{}] 收到带 echo 的帧但 pending 里没匹配项 echo={} pendingKeys={}",
                            sessionLabel, echo, pending.keys,
                        )
                    }
                    // 心跳元事件：更新连接最近心跳时间戳；不再调用 dispatcher（dispatcher 内部 fast-path 也会丢弃）
                    if (isHeartbeat(element)) {
                        onHeartbeat()
                        continue
                    }
                    val bot = botSupplier()
                    if (bot == null) {
                        logger.debug("[{}] 握手未完成，丢弃事件帧", sessionLabel)
                        continue
                    }
                    val dispatcher = OneBotEventDispatcher(bot, eventBus)
                    scope.launch { dispatcher.dispatch(element) }
                }
            }

            is Frame.Close -> {
                val reason = frame.readReason()
                logger.warn(
                    "[{}] 对端主动关闭连接 code={} message={}",
                    sessionLabel, reason?.code, reason?.message,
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
}

/** 是否为 OneBot heartbeat meta event。 */
private fun isHeartbeat(json: JsonObject): Boolean {
    val postType = (json["post_type"] as? JsonPrimitive)?.content
    if (postType != "meta_event") return false
    val type = (json["meta_event_type"] as? JsonPrimitive)?.content
    return type == "heartbeat"
}
