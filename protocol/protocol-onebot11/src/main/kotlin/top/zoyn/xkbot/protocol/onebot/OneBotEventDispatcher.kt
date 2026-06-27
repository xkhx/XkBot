package top.zoyn.xkbot.protocol.onebot

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.event.AnonymousInfo
import top.zoyn.xkbot.api.event.BotLifecycleEvent
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.FriendAddEvent
import top.zoyn.xkbot.api.event.FriendRequestEvent
import top.zoyn.xkbot.api.event.GroupAdminChangeEvent
import top.zoyn.xkbot.api.event.GroupDecreaseEvent
import top.zoyn.xkbot.api.event.GroupFileInfo
import top.zoyn.xkbot.api.event.GroupHonorEvent
import top.zoyn.xkbot.api.event.GroupIncreaseEvent
import top.zoyn.xkbot.api.event.GroupLuckyKingEvent
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.GroupMessageRecallEvent
import top.zoyn.xkbot.api.event.GroupMuteEvent
import top.zoyn.xkbot.api.event.GroupPokeEvent
import top.zoyn.xkbot.api.event.GroupRequestEvent
import top.zoyn.xkbot.api.event.GroupUploadEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageRecallEvent
import top.zoyn.xkbot.api.message.Message

/**
 * 把 OneBot 上行 JSON 转成框架事件并发布到 [EventBus]。
 *
 * 覆盖: 
 * - `post_type=meta_event`: 心跳 fast-path 丢弃；`lifecycle` 发 [BotLifecycleEvent]
 * - `post_type=message`: [GroupMessageEvent] / [PrivateMessageEvent]
 * - `post_type=notice`: 群增减员、撤回、禁言、管理变动
 * - `post_type=request`: 好友 / 群申请
 *
 * 设计点: 所有 sub_type 用专属 enum 表示，未知值落 `UNKNOWN`，避免不同 OneBot 实现
 * （go-cqhttp / Lagrange / NapCat）字符串差异让框架挂掉。
 */
internal class OneBotEventDispatcher(
    private val bot: Bot,
    private val eventBus: EventBus,
) {
    private val logger = LoggerFactory.getLogger(OneBotEventDispatcher::class.java)

    /**
     * 聊天消息独立 logger，名字固定为 `Chat`。
     *
     * 该 logger 在 `app/src/main/resources/logback.xml` 中配置为 `additivity=false`，
     * 仅写到 `logs/chat.log` + STDOUT，不会污染 `logs/xkbot.log`。聊天日志正文走
     * [top.zoyn.xkbot.api.message.Message.toLogString]，不输出原始结构化对象。
     */
    private val chatLogger = LoggerFactory.getLogger("Chat")

    suspend fun dispatch(json: JsonElement) {
        if (json !is JsonObject) return
        val postType = (json["post_type"] as? JsonPrimitive)?.content ?: return
        when (postType) {
            "meta_event" -> handleMeta(json)
            "message" -> handleMessage(json)
            "notice" -> handleNotice(json)
            "request" -> handleRequest(json)
            else -> logger.debug("忽略未识别 post_type={} body={}", postType, json)
        }
    }

    // ---------------------------------------------------------------------
    // meta
    // ---------------------------------------------------------------------

    private suspend fun handleMeta(json: JsonObject) {
        val type = (json["meta_event_type"] as? JsonPrimitive)?.content
        when (type) {
            // 心跳每秒一次，长跑会刷屏 logback queue，直接 fast-path 丢弃
            "heartbeat" -> return
            "lifecycle" -> {
                val sub = (json["sub_type"] as? JsonPrimitive)?.content
                eventBus.publish(BotLifecycleEvent(bot = bot, subType = mapLifecycleSubType(sub)))
            }
            else -> logger.trace("忽略未识别 meta_event_type={}", type)
        }
    }

    // ---------------------------------------------------------------------
    // message
    // ---------------------------------------------------------------------

    private suspend fun handleMessage(json: JsonObject) {
        val messageType = (json["message_type"] as? JsonPrimitive)?.content
        val senderObj = json["sender"] as? JsonObject
        val nickname = senderObj?.string("nickname")
        val senderId = json.long("user_id") ?: return
        val messageId = json.string("message_id") ?: ""
        val subType = json.string("sub_type") ?: ""
        val rawMessage = json.string("raw_message") ?: ""
        val font = json.int("font") ?: 0
        val content: Message = MessageCodec.decodeStringOrArray(json["message"])
        // 入近期消息缓存：撤回事件回填原文用；空 messageId 由缓存层自身过滤
        top.zoyn.xkbot.core.message.RecentMessageCache.put(messageId, content)

        when (messageType) {
            "group" -> {
                val groupId = (json["group_id"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return
                logChat(messageType = "Group", target = groupId.toString(), nickname = nickname, senderId = senderId, content = content)
                eventBus.publish(
                    GroupMessageEvent(
                        bot = bot,
                        groupId = groupId,
                        senderId = senderId,
                        senderNickname = nickname,
                        message = content,
                        messageId = messageId,
                        subType = subType,
                        rawMessage = rawMessage,
                        font = font,
                        anonymous = parseAnonymous(json["anonymous"] as? JsonObject),
                        senderCard = senderObj?.string("card"),
                        senderSex = senderObj?.string("sex"),
                        senderAge = senderObj?.int("age"),
                        senderArea = senderObj?.string("area"),
                        senderLevel = senderObj?.string("level"),
                        senderRole = senderObj?.string("role"),
                        senderTitle = senderObj?.string("title"),
                    )
                )
            }

            "private" -> {
                logChat(messageType = "Private", target = null, nickname = nickname, senderId = senderId, content = content)
                eventBus.publish(
                    PrivateMessageEvent(
                        bot = bot,
                        senderId = senderId,
                        senderNickname = nickname,
                        message = content,
                        messageId = messageId,
                        subType = subType,
                        rawMessage = rawMessage,
                        font = font,
                        senderSex = senderObj?.string("sex"),
                        senderAge = senderObj?.int("age"),
                    )
                )
            }

            else -> logger.debug("忽略消息类型 {} body={}", messageType, json)
        }
    }

    /**
     * 把一条收到的群 / 私聊消息写入 `Chat` logger。
     *
     * 输出格式: `[OneBot][<Group:gid|Private>] <nickname>(<qq>): <toLogString 内容>`，
     * 与任务文档 §1 / §7 中给出的示例对齐。
     */
    private fun logChat(
        messageType: String,
        target: String?,
        nickname: String?,
        senderId: Long,
        content: Message,
    ) {
        val locator = if (target != null) "[OneBot][$messageType:$target]" else "[OneBot][$messageType]"
        val displayName = nickname ?: senderId.toString()
        chatLogger.info("{} {}({}): {}", locator, displayName, senderId, content.toLogString())
    }

    // ---------------------------------------------------------------------
    // notice
    // ---------------------------------------------------------------------

    private suspend fun handleNotice(json: JsonObject) {
        val noticeType = (json["notice_type"] as? JsonPrimitive)?.content
        when (noticeType) {
            "group_upload" -> {
                val groupId = json.long("group_id") ?: return
                val userId = json.long("user_id") ?: return
                val fileObj = json["file"] as? JsonObject ?: return
                eventBus.publish(
                    GroupUploadEvent(
                        bot = bot,
                        groupId = groupId,
                        userId = userId,
                        file = GroupFileInfo(
                            id = fileObj.string("id") ?: "",
                            name = fileObj.string("name") ?: "",
                            size = fileObj.long("size") ?: 0L,
                            busId = fileObj.long("busid") ?: 0L,
                        ),
                    )
                )
            }

            "friend_add" -> {
                val userId = json.long("user_id") ?: return
                eventBus.publish(FriendAddEvent(bot = bot, userId = userId))
            }

            "notify" -> handleNotify(json)

            "group_increase" -> {
                val groupId = json.long("group_id") ?: return
                val userId = json.long("user_id") ?: return
                val operatorId = json.long("operator_id") ?: 0L
                val sub = (json["sub_type"] as? JsonPrimitive)?.content
                eventBus.publish(
                    GroupIncreaseEvent(
                        bot = bot,
                        groupId = groupId,
                        userId = userId,
                        operatorId = operatorId,
                        subType = mapGroupIncreaseSubType(sub),
                    )
                )
            }

            "group_decrease" -> {
                val groupId = json.long("group_id") ?: return
                val userId = json.long("user_id") ?: return
                val operatorId = json.long("operator_id") ?: 0L
                val sub = (json["sub_type"] as? JsonPrimitive)?.content
                eventBus.publish(
                    GroupDecreaseEvent(
                        bot = bot,
                        groupId = groupId,
                        userId = userId,
                        operatorId = operatorId,
                        subType = mapGroupDecreaseSubType(sub),
                    )
                )
            }

            "group_recall" -> {
                val groupId = json.long("group_id") ?: return
                val userId = json.long("user_id") ?: return
                val operatorId = json.long("operator_id") ?: 0L
                val messageId = (json["message_id"] as? JsonPrimitive)?.content.orEmpty()
                eventBus.publish(
                    GroupMessageRecallEvent(
                        bot = bot,
                        groupId = groupId,
                        userId = userId,
                        operatorId = operatorId,
                        messageId = messageId,
                        originalMessage = top.zoyn.xkbot.core.message.RecentMessageCache.get(messageId),
                    )
                )
            }

            "friend_recall" -> {
                val userId = json.long("user_id") ?: return
                val messageId = (json["message_id"] as? JsonPrimitive)?.content.orEmpty()
                eventBus.publish(
                    PrivateMessageRecallEvent(
                        bot = bot,
                        userId = userId,
                        messageId = messageId,
                        originalMessage = top.zoyn.xkbot.core.message.RecentMessageCache.get(messageId),
                    )
                )
            }

            "group_ban" -> {
                val groupId = json.long("group_id") ?: return
                val userId = json.long("user_id") ?: 0L  // 全员禁言时 user_id 通常 = 0
                val operatorId = json.long("operator_id") ?: 0L
                val duration = json.long("duration") ?: 0L
                val sub = json.string("sub_type")
                eventBus.publish(
                    GroupMuteEvent(
                        bot = bot,
                        groupId = groupId,
                        userId = userId,
                        operatorId = operatorId,
                        durationSeconds = duration,
                        subType = mapGroupMuteSubType(sub),
                    )
                )
            }

            "group_admin" -> {
                val groupId = json.long("group_id") ?: return
                val userId = json.long("user_id") ?: return
                val sub = (json["sub_type"] as? JsonPrimitive)?.content
                eventBus.publish(
                    GroupAdminChangeEvent(
                        bot = bot,
                        groupId = groupId,
                        userId = userId,
                        subType = mapGroupAdminSubType(sub),
                    )
                )
            }

            null -> logger.debug("notice 缺少 notice_type body={}", json)
            else -> logger.debug("忽略未识别 notice_type={} body={}", noticeType, json)
        }
    }

    private suspend fun handleNotify(json: JsonObject) {
        val subType = json.string("sub_type")
        when (subType) {
            "poke" -> {
                val groupId = json.long("group_id") ?: return
                val userId = json.long("user_id") ?: return
                val targetId = json.long("target_id") ?: return
                eventBus.publish(
                    GroupPokeEvent(
                        bot = bot,
                        groupId = groupId,
                        userId = userId,
                        targetId = targetId,
                    )
                )
            }

            "lucky_king" -> {
                val groupId = json.long("group_id") ?: return
                val userId = json.long("user_id") ?: return
                val targetId = json.long("target_id") ?: return
                eventBus.publish(
                    GroupLuckyKingEvent(
                        bot = bot,
                        groupId = groupId,
                        userId = userId,
                        targetId = targetId,
                    )
                )
            }

            "honor" -> {
                val groupId = json.long("group_id") ?: return
                val userId = json.long("user_id") ?: return
                eventBus.publish(
                    GroupHonorEvent(
                        bot = bot,
                        groupId = groupId,
                        userId = userId,
                        honorType = mapGroupHonorType(json.string("honor_type")),
                    )
                )
            }

            null -> logger.debug("notify 缺少 sub_type body={}", json)
            else -> logger.debug("忽略未识别 notify sub_type={} body={}", subType, json)
        }
    }

    // ---------------------------------------------------------------------
    // request
    // ---------------------------------------------------------------------

    private suspend fun handleRequest(json: JsonObject) {
        val requestType = (json["request_type"] as? JsonPrimitive)?.content
        val flag = (json["flag"] as? JsonPrimitive)?.content ?: ""
        val comment = (json["comment"] as? JsonPrimitive)?.content.orEmpty()
        when (requestType) {
            "friend" -> {
                val userId = json.long("user_id") ?: return
                eventBus.publish(
                    FriendRequestEvent(
                        bot = bot,
                        userId = userId,
                        comment = comment,
                        flag = flag,
                    )
                )
            }

            "group" -> {
                val groupId = json.long("group_id") ?: return
                val userId = json.long("user_id") ?: return
                val sub = (json["sub_type"] as? JsonPrimitive)?.content
                eventBus.publish(
                    GroupRequestEvent(
                        bot = bot,
                        groupId = groupId,
                        userId = userId,
                        subType = mapGroupRequestSubType(sub),
                        comment = comment,
                        flag = flag,
                    )
                )
            }

            null -> logger.debug("request 缺少 request_type body={}", json)
            else -> logger.debug("忽略未识别 request_type={} body={}", requestType, json)
        }
    }

    // ---------------------------------------------------------------------
    // sub_type 映射
    // ---------------------------------------------------------------------

    private fun mapLifecycleSubType(s: String?): BotLifecycleEvent.SubType = when (s) {
        "enable" -> BotLifecycleEvent.SubType.ENABLE
        "disable" -> BotLifecycleEvent.SubType.DISABLE
        "connect" -> BotLifecycleEvent.SubType.CONNECT
        else -> BotLifecycleEvent.SubType.UNKNOWN
    }

    private fun mapGroupIncreaseSubType(s: String?): GroupIncreaseEvent.SubType = when (s) {
        "approve" -> GroupIncreaseEvent.SubType.APPROVE
        "invite" -> GroupIncreaseEvent.SubType.INVITE
        else -> GroupIncreaseEvent.SubType.UNKNOWN
    }

    private fun mapGroupDecreaseSubType(s: String?): GroupDecreaseEvent.SubType = when (s) {
        "leave" -> GroupDecreaseEvent.SubType.LEAVE
        "kick" -> GroupDecreaseEvent.SubType.KICK
        "kick_me" -> GroupDecreaseEvent.SubType.KICK_ME
        else -> GroupDecreaseEvent.SubType.UNKNOWN
    }

    private fun mapGroupAdminSubType(s: String?): GroupAdminChangeEvent.SubType = when (s) {
        "set" -> GroupAdminChangeEvent.SubType.SET
        "unset" -> GroupAdminChangeEvent.SubType.UNSET
        else -> GroupAdminChangeEvent.SubType.UNKNOWN
    }

    private fun mapGroupMuteSubType(s: String?): GroupMuteEvent.SubType = when (s) {
        "ban" -> GroupMuteEvent.SubType.BAN
        "lift_ban" -> GroupMuteEvent.SubType.LIFT_BAN
        else -> GroupMuteEvent.SubType.UNKNOWN
    }

    private fun mapGroupHonorType(s: String?): GroupHonorEvent.HonorType = when (s) {
        "talkative" -> GroupHonorEvent.HonorType.TALKATIVE
        "performer" -> GroupHonorEvent.HonorType.PERFORMER
        "emotion" -> GroupHonorEvent.HonorType.EMOTION
        else -> GroupHonorEvent.HonorType.UNKNOWN
    }

    private fun mapGroupRequestSubType(s: String?): GroupRequestEvent.SubType = when (s) {
        "add" -> GroupRequestEvent.SubType.ADD
        "invite" -> GroupRequestEvent.SubType.INVITE
        else -> GroupRequestEvent.SubType.UNKNOWN
    }

    private fun parseAnonymous(obj: JsonObject?): AnonymousInfo? {
        if (obj == null) return null
        return AnonymousInfo(
            id = obj.long("id") ?: 0L,
            name = obj.string("name") ?: "",
            flag = obj.string("flag") ?: "",
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    /** OneBot 数字字段在不同实现里可能是 number 也可能是 string，都尽量当 string 取再 toLong。 */
    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.content?.toLongOrNull()
}
