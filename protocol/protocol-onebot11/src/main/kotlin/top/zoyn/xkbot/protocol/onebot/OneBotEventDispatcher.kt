package top.zoyn.xkbot.protocol.onebot

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message

/**
 * 把 OneBot 上行 JSON 转成框架事件并发布到 [EventBus]。
 *
 * 第一版只处理：
 * - `post_type=meta_event`：仅 trace 日志，不发布。
 * - `post_type=message`：解析为 [GroupMessageEvent] / [PrivateMessageEvent]。
 * - 其它 post_type：仅 debug 日志。
 */
internal class OneBotEventDispatcher(
    private val bot: Bot,
    private val eventBus: EventBus,
) {
    private val logger = LoggerFactory.getLogger(OneBotEventDispatcher::class.java)

    suspend fun dispatch(json: JsonElement) {
        if (json !is JsonObject) return
        val postType = (json["post_type"] as? JsonPrimitive)?.content ?: return
        when (postType) {
            "meta_event" -> {
                // 心跳每秒一次，长跑会刷屏 logback queue，直接 fast-path 丢弃
                val type = (json["meta_event_type"] as? JsonPrimitive)?.content
                if (type == "heartbeat") return
                logger.trace("收到 meta_event: {}", json)
            }
            "message" -> handleMessage(json)
            else -> logger.debug("忽略未识别 post_type={} body={}", postType, json)
        }
    }

    private suspend fun handleMessage(json: JsonObject) {
        val messageType = (json["message_type"] as? JsonPrimitive)?.content
        val senderObj = json["sender"] as? JsonObject
        val nickname = (senderObj?.get("nickname") as? JsonPrimitive)?.content
        val senderId = (json["user_id"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return
        val messageId = (json["message_id"] as? JsonPrimitive)?.content ?: ""
        val content: Message = MessageCodec.decodeStringOrArray(json["message"])

        when (messageType) {
            "group" -> {
                val groupId = (json["group_id"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return
                eventBus.publish(
                    GroupMessageEvent(
                        bot = bot,
                        groupId = groupId,
                        senderId = senderId,
                        senderNickname = nickname,
                        message = content,
                        messageId = messageId,
                    )
                )
            }

            "private" -> {
                eventBus.publish(
                    PrivateMessageEvent(
                        bot = bot,
                        senderId = senderId,
                        senderNickname = nickname,
                        message = content,
                        messageId = messageId,
                    )
                )
            }

            else -> logger.debug("忽略消息类型 {} body={}", messageType, json)
        }
    }
}
