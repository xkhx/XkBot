package top.zoyn.xkbot.protocol.qqbot

import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.event.BotEvent
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.FriendAddEvent
import top.zoyn.xkbot.api.event.GroupDecreaseEvent
import top.zoyn.xkbot.api.event.GroupIncreaseEvent
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.GroupRequestEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.qqbot.QqC2cReceiveSwitchEvent
import top.zoyn.xkbot.api.qqbot.QqFriendRemoveEvent
import top.zoyn.xkbot.api.qqbot.QqGroupJoinRequestEvent
import top.zoyn.xkbot.api.qqbot.QqGroupReceiveSwitchEvent
import top.zoyn.xkbot.api.qqbot.QqInteractionEvent
import top.zoyn.xkbot.api.qqbot.QqJoinAutoApprovedEvent
import top.zoyn.xkbot.api.qqbot.QqPlatform
import top.zoyn.xkbot.api.qqbot.QqReviewQuestion

/** 官方 Bot 的 [Bot] 实现。 */
internal class QqBot(
    override val id: Long,
    override val client: BotClient,
) : Bot {
    override val platform: String = QqPlatform.PLATFORM
}

/**
 * 官方 Bot 的事件分发器。
 *
 * 负责把官方 `{t, d}` 负载翻译成框架事件，并在发布时把 [QqReplyContext] 放进协程上下文，
 * 使监听器与命令处理里的 `reply()` 自动成为合法的被动回复。
 */
public class QqEventDispatcher(
    private val profile: QqBotProfile,
    private val bot: Bot,
    private val client: QqBotClient,
    private val mapper: QqIdMapper,
    private val eventBus: EventBus,
    private val logger: Logger = LoggerFactory.getLogger(QqEventDispatcher::class.java),
) {
    private val appId: String = profile.appId
    private val botId: Long = profile.botId

    /** 聊天流水日志：与 OneBot 一致，走 `Chat` logger，格式 `[QQ官方][Group:gid] 昵称(id): 内容`。 */
    private val chatLogger = LoggerFactory.getLogger("Chat")

    /** 已按消息 ID 去重（官方明确可能重复推送，且全量模式可能与 @ 模式双推）。 */
    private val seenMessageIds = object : LinkedHashMap<String, Long>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean =
            size > MAX_SEEN_MESSAGES
    }

    /** 机器人自身 openid，用于判断"是否 @ 了我"。握手后由适配器设置。 */
    @Volatile
    public var selfOpenId: String? = null

    /** 分派一条 `op 0` 事件。 */
    public suspend fun dispatch(eventType: String, envelopeId: String?, data: JsonObject) {
        client.touch()
        when (eventType) {
            "GROUP_AT_MESSAGE_CREATE" -> onGroupMessage(data, atBot = true)
            "GROUP_MESSAGE_CREATE" -> onGroupMessage(data, atBot = false)
            "C2C_MESSAGE_CREATE" -> onC2cMessage(data)
            "GROUP_ADD_ROBOT" -> onGroupAddRobot(data, envelopeId)
            "GROUP_DEL_ROBOT" -> onGroupDelRobot(data)
            "GROUP_JOIN_REQUEST" -> onGroupJoinRequest(data)
            "GROUP_MEMBER_ADD", "GROUP_MEMBER_REMOVE" -> onGroupMemberChange(eventType, data)
            "FRIEND_ADD" -> onFriendAdd(data, envelopeId)
            "FRIEND_DEL" -> onFriendDel(data)
            "GROUP_MSG_RECEIVE", "GROUP_MSG_REJECT" -> onGroupReceiveSwitch(eventType, data)
            "C2C_MSG_RECEIVE", "C2C_MSG_REJECT" -> onC2cReceiveSwitch(eventType, data)
            "INTERACTION_CREATE" -> onInteraction(data)
            "READY", "RESUMED" -> logger.debug("QQ 官方 Bot 会话就绪：{}", eventType)
            else -> logger.debug("未处理的官方事件类型：{}", eventType)
        }
    }

    // ------------------------------------------------------------------
    // 消息
    // ------------------------------------------------------------------

    private suspend fun onGroupMessage(data: JsonObject, atBot: Boolean) {
        if (!markSeen(data)) return
        val groupOpenId = data.stringOrNull("group_openid") ?: return
        val author = data["author"] as? JsonObject
        val memberOpenId = author?.stringOrNull("member_openid") ?: author?.stringOrNull("id") ?: return
        val groupId = mapper.resolveGroup(appId, groupOpenId)
        val userId = mapper.resolveUser(
            appId = appId,
            openId = memberOpenId,
            unionOpenId = author?.stringOrNull("union_openid"),
            nickname = author?.stringOrNull("username"),
        )
        val messageId = data.stringOrNull("id") ?: return
        val message = buildMessage(data, groupOpenId)
        val mentioned = atBot || mentionsSelf(data)
        val target = QqReplyTarget(appId, QqTargetKind.GROUP, groupOpenId, groupId)

        client.recordInbound(target, messageId, System.currentTimeMillis())

        val event = GroupMessageEvent(
            bot = bot,
            groupId = groupId,
            senderId = userId,
            senderNickname = author?.stringOrNull("username")?.takeIf { it.isNotEmpty() },
            message = message,
            messageId = messageId,
            subType = if (mentioned) "normal" else "all_message",
            rawMessage = data.stringOrNull("content").orEmpty(),
            senderRole = author?.stringOrNull("member_role"),
        )
        logger.debug(
            "官方 Bot 群消息：群={} 用户={} 类型={}",
            groupId, userId, if (mentioned) "@机器人" else "全量模式",
        )
        chatLogger.info("{} {}({}): {}", locator(target), event.senderNickname ?: userId, userId, message.toLogString())
        publishWithContext(event, QqReplyContext(target, msgId = messageId))
    }

    private suspend fun onC2cMessage(data: JsonObject) {
        if (!markSeen(data)) return
        val author = data["author"] as? JsonObject
        val openId = author?.stringOrNull("user_openid")
            ?: author?.stringOrNull("id")
            ?: data.stringOrNull("openid")
            ?: return
        val userId = mapper.resolveUser(
            appId = appId,
            openId = openId,
            unionOpenId = author?.stringOrNull("union_openid"),
            nickname = author?.stringOrNull("username"),
        )
        val messageId = data.stringOrNull("id") ?: return
        val message = buildMessage(data, null)
        val target = QqReplyTarget(appId, QqTargetKind.C2C, openId, userId)

        client.recordInbound(target, messageId, System.currentTimeMillis())

        val event = PrivateMessageEvent(
            bot = bot,
            senderId = userId,
            senderNickname = author?.stringOrNull("username")?.takeIf { it.isNotEmpty() },
            message = message,
            messageId = messageId,
            subType = "friend",
            rawMessage = data.stringOrNull("content").orEmpty(),
        )
        chatLogger.info("{} {}({}): {}", locator(target), event.senderNickname ?: userId, userId, message.toLogString())
        publishWithContext(event, QqReplyContext(target, msgId = messageId))
    }

    /** 组装消息体：正文 + 引用 + 附件。 */
    private suspend fun buildMessage(data: JsonObject, groupOpenId: String?): Message {
        val segments = mutableListOf<MessageSegment>()
        val refIdx = refIndex(data)
        if (refIdx != null) segments += MessageSegment.Reply(refIdx)
        segments += QqMessageCodec.decodeContent(data.stringOrNull("content").orEmpty()) { openId ->
            mapper.resolveUser(appId, openId)
        }
        val attachments = (data["attachments"] as? JsonArray)?.mapNotNull { element ->
            (element as? JsonObject)?.let { obj ->
                QqAttachment(
                    url = obj.stringOrNull("url").orEmpty(),
                    contentType = obj.stringOrNull("content_type").orEmpty(),
                    filename = obj.stringOrNull("filename").orEmpty(),
                    size = obj.stringOrNull("size")?.toLongOrNull() ?: 0L,
                    width = obj.stringOrNull("width")?.toIntOrNull() ?: 0,
                    height = obj.stringOrNull("height")?.toIntOrNull() ?: 0,
                    wavUrl = obj.stringOrNull("voice_wav_url"),
                    asrText = obj.stringOrNull("asr_refer_text"),
                )
            }
        }.orEmpty()
        segments += QqMessageCodec.decodeAttachments(attachments)
        if (groupOpenId == null) {
            logger.debug("单聊消息组装完成，段数={}", segments.size)
        }
        return Message(segments)
    }

    /** 取 `message_scene.ext` 里的 `ref_msg_idx`。 */
    private fun refIndex(data: JsonObject): String? {
        val ext = ((data["message_scene"] as? JsonObject)?.get("ext") as? JsonArray) ?: return null
        return ext.mapNotNull { it.toString().trim('"') }
            .firstOrNull { it.startsWith("ref_msg_idx=") }
            ?.removePrefix("ref_msg_idx=")
            ?.takeIf { it.isNotEmpty() }
    }

    /**
     * 判断消息是否 @ 了机器人。
     *
     * 依据可信度依次判断：mentions 含自身 openid → 正文含 `<@自身openid>`。
     * 全量模式与 @ 模式双推的兜底在 [dispatch] 层用消息 ID 去重 + [atBot] 参数解决。
     */
    private fun mentionsSelf(data: JsonObject): Boolean {
        val self = selfOpenId ?: return false
        val mentions = data["mentions"] as? JsonArray
        if (mentions != null) {
            for (element in mentions) {
                val obj = element as? JsonObject ?: continue
                if (obj.stringOrNull("member_openid") == self || obj.stringOrNull("id") == self) return true
            }
        }
        return data.stringOrNull("content")?.contains("<@$self>") == true
    }

    /** 聊天日志的位置前缀，与 OneBot 的 `[OneBot][Group:gid]` 对齐。 */
    private fun locator(target: QqReplyTarget): String =
        if (target.kind == QqTargetKind.GROUP) {
            "[QQ官方][Group:${target.mappedId}]"
        } else {
            "[QQ官方][Private]"
        }

    private fun markSeen(data: JsonObject): Boolean {        val id = data.stringOrNull("id") ?: return true
        synchronized(seenMessageIds) {
            if (seenMessageIds.containsKey(id)) {
                logger.debug("忽略重复推送的消息：{}", id)
                return false
            }
            seenMessageIds[id] = System.currentTimeMillis()
        }
        return true
    }

    // ------------------------------------------------------------------
    // 群 / 好友事件
    // ------------------------------------------------------------------

    private suspend fun onGroupAddRobot(data: JsonObject, envelopeId: String?) {
        val groupOpenId = data.stringOrNull("group_openid") ?: return
        val groupId = mapper.resolveGroup(appId, groupOpenId)
        val operatorOpenId = data.stringOrNull("op_member_openid")
        val operatorId = operatorOpenId?.let { mapper.resolveUser(appId, it) } ?: 0L
        val target = QqReplyTarget(appId, QqTargetKind.GROUP, groupOpenId, groupId)
        if (envelopeId != null) client.recordInbound(target, envelopeId, System.currentTimeMillis(), eventId = envelopeId)
        publishWithContext(
            GroupIncreaseEvent(
                bot = bot,
                groupId = groupId,
                userId = botId,
                operatorId = operatorId,
                subType = GroupIncreaseEvent.SubType.INVITE,
            ),
            QqReplyContext(target, eventId = envelopeId),
        )
    }

    private suspend fun onGroupDelRobot(data: JsonObject) {
        val groupOpenId = data.stringOrNull("group_openid") ?: return
        val groupId = mapper.resolveGroup(appId, groupOpenId)
        val operatorOpenId = data.stringOrNull("op_member_openid")
        val operatorId = operatorOpenId?.let { mapper.resolveUser(appId, it) } ?: 0L
        publishWithContext(
            GroupDecreaseEvent(
                bot = bot,
                groupId = groupId,
                userId = botId,
                operatorId = operatorId,
                subType = GroupDecreaseEvent.SubType.KICK_ME,
            ),
            null,
        )
    }

    private suspend fun onGroupJoinRequest(data: JsonObject) {
        val groupOpenId = data.stringOrNull("group_openid") ?: return
        val memberOpenId = data.stringOrNull("member_openid") ?: return
        val joinRequestId = data.stringOrNull("join_request_id") ?: return
        val groupId = mapper.resolveGroup(appId, groupOpenId)
        val userId = mapper.resolveUser(appId, memberOpenId, data.stringOrNull("union_openid"), data.stringOrNull("username"))
        val nickname = data.stringOrNull("username")
        val verifyInfo = data["verify_info"] as? JsonObject
        val questions = (verifyInfo?.get("review_qa_list") as? JsonArray)?.mapNotNull { element ->
            (element as? JsonObject)?.let {
                QqReviewQuestion(
                    question = it.stringOrNull("question").orEmpty(),
                    answer = it.stringOrNull("answer").orEmpty(),
                )
            }
        }.orEmpty()
        val comment = buildString {
            verifyInfo?.stringOrNull("verify_message")?.takeIf { it.isNotEmpty() }?.let { append(it) }
            if (questions.isNotEmpty()) {
                if (isNotEmpty()) append(" | ")
                append(questions.joinToString("; ") { "${it.question}: ${it.answer}" })
            }
        }

        // 自动审批通过的申请不再发布可处理的 GroupRequestEvent，避免插件重复审批
        val autoApproved = data["auto_approved"] as? JsonObject
        if (autoApproved != null) {
            publishWithContext(
                QqJoinAutoApprovedEvent(
                    bot = bot,
                    groupId = groupId,
                    userId = userId,
                    nickname = nickname,
                    joinRequestId = joinRequestId,
                    strategyId = autoApproved.stringOrNull("strategy_id").orEmpty(),
                ),
                null,
            )
            return
        }

        publishWithContext(
            QqGroupJoinRequestEvent(
                bot = bot,
                groupId = groupId,
                userId = userId,
                groupOpenId = groupOpenId,
                openId = memberOpenId,
                nickname = nickname,
                joinRequestId = joinRequestId,
                riskTips = data.stringOrNull("risk_tips").orEmpty(),
                riskLevel = riskLevelOf(data),
                applySource = data.stringOrNull("apply_source").orEmpty(),
                invitedBy = data.stringOrNull("invited_by").orEmpty(),
                verifyMethod = verifyInfo?.stringOrNull("method").orEmpty(),
                verifyMessage = verifyInfo?.stringOrNull("verify_message").orEmpty(),
                reviewQuestions = questions,
            ),
            null,
        )

        val subType = if (data.stringOrNull("apply_source") == "invited") {
            GroupRequestEvent.SubType.INVITE
        } else {
            GroupRequestEvent.SubType.ADD
        }
        publishWithContext(
            GroupRequestEvent(
                bot = bot,
                groupId = groupId,
                userId = userId,
                subType = subType,
                comment = comment,
                flag = QqRequestFlag.encode(groupOpenId, memberOpenId, joinRequestId),
            ),
            null,
        )
    }

    private fun riskLevelOf(data: JsonObject): String {
        val tips = data.stringOrNull("risk_tips").orEmpty()
        return when {
            tips.isEmpty() -> ""
            tips.startsWith("warning", ignoreCase = true) -> "warning"
            else -> "top"
        }
    }

    private suspend fun onGroupMemberChange(eventType: String, data: JsonObject) {
        val groupOpenId = data.stringOrNull("group_openid") ?: return
        val memberOpenId = data.stringOrNull("member_openid") ?: return
        val groupId = mapper.resolveGroup(appId, groupOpenId)
        val userId = mapper.resolveUser(appId, memberOpenId)
        val timestamp = (data.stringOrNull("timestamp")?.toLongOrNull() ?: 0L) * 1000
        if (eventType == "GROUP_MEMBER_ADD") {
            publishWithContext(
                GroupIncreaseEvent(
                    bot = bot,
                    groupId = groupId,
                    userId = userId,
                    operatorId = 0L,
                    subType = GroupIncreaseEvent.SubType.APPROVE,
                    timestamp = timestamp.takeIf { it > 0 } ?: System.currentTimeMillis(),
                ),
                null,
            )
        } else {
            // 官方不区分主动退群与被踢，也不提供操作人
            publishWithContext(
                GroupDecreaseEvent(
                    bot = bot,
                    groupId = groupId,
                    userId = userId,
                    operatorId = 0L,
                    subType = GroupDecreaseEvent.SubType.UNKNOWN,
                    timestamp = timestamp.takeIf { it > 0 } ?: System.currentTimeMillis(),
                ),
                null,
            )
        }
    }

    private suspend fun onFriendAdd(data: JsonObject, envelopeId: String?) {
        val openId = data.stringOrNull("openid") ?: data.stringOrNull("user_openid") ?: return
        val userId = mapper.resolveUser(appId, openId)
        val target = QqReplyTarget(appId, QqTargetKind.C2C, openId, userId)
        if (envelopeId != null) client.recordInbound(target, envelopeId, System.currentTimeMillis(), eventId = envelopeId)
        publishWithContext(FriendAddEvent(bot = bot, userId = userId), QqReplyContext(target, eventId = envelopeId))
    }

    private suspend fun onFriendDel(data: JsonObject) {
        val openId = data.stringOrNull("openid") ?: data.stringOrNull("user_openid") ?: return
        publishWithContext(
            QqFriendRemoveEvent(bot = bot, userId = mapper.resolveUser(appId, openId), openId = openId),
            null,
        )
    }

    private suspend fun onGroupReceiveSwitch(eventType: String, data: JsonObject) {
        val groupOpenId = data.stringOrNull("group_openid") ?: return
        publishWithContext(
            QqGroupReceiveSwitchEvent(
                bot = bot,
                groupId = mapper.resolveGroup(appId, groupOpenId),
                enabled = eventType == "GROUP_MSG_RECEIVE",
            ),
            null,
        )
    }

    private suspend fun onC2cReceiveSwitch(eventType: String, data: JsonObject) {
        val openId = data.stringOrNull("openid") ?: data.stringOrNull("user_openid") ?: return
        publishWithContext(
            QqC2cReceiveSwitchEvent(
                bot = bot,
                userId = mapper.resolveUser(appId, openId),
                openId = openId,
                enabled = eventType == "C2C_MSG_RECEIVE",
            ),
            null,
        )
    }

    private suspend fun onInteraction(data: JsonObject) {
        val interactionId = data.stringOrNull("id") ?: return
        val scene = data.stringOrNull("scene").orEmpty()
        val groupOpenId = data.stringOrNull("group_openid")
        val userOpenId = data.stringOrNull("user_openid")
            ?: data.stringOrNull("group_member_openid")
            ?: data.stringOrNull("openid")
        val resolved = data["data"] as? JsonObject
        val resolvedData = resolved?.get("resolved") as? JsonObject
        val buttonId = resolvedData?.stringOrNull("button_id")
        val buttonData = resolvedData?.stringOrNull("button_data")
        val messageId = resolvedData?.stringOrNull("message_id")

        val groupId = groupOpenId?.let { mapper.resolveGroup(appId, it) }
        val userId = userOpenId?.let { mapper.resolveUser(appId, it) }

        val event = QqInteractionEvent(
            bot = bot,
            interactionId = interactionId,
            interactionType = data.stringOrNull("type")?.toIntOrNull() ?: 0,
            scene = scene,
            userId = userId,
            groupId = groupId,
            openId = userOpenId.orEmpty(),
            groupOpenId = groupOpenId,
            buttonId = buttonId,
            buttonData = parseButtonData(buttonData),
            messageId = messageId,
        )
        publishWithContext(event, null)
        // 按钮类互动必须应答，否则用户端一直转圈
        if (!event.isAcked) {
            runCatching { client.ackInteraction(interactionId, 0) }
                .onFailure { logger.debug("互动事件兜底应答失败：{} {}", interactionId, it.message) }
        }
    }

    private fun parseButtonData(raw: String?): Map<String, String> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val parsed = runCatching {
            kotlinx.serialization.json.Json.parseToJsonElement(raw) as? JsonObject
        }.getOrNull() ?: return emptyMap()
        return parsed.mapNotNull { (key, value) ->
            val text = runCatching { value.toString().trim('"') }.getOrNull() ?: return@mapNotNull null
            key to text
        }.toMap()
    }

    // ------------------------------------------------------------------
    // 发布
    // ------------------------------------------------------------------

    /** 带回复上下文发布；[context] 为 null 时按普通事件发布。 */
    private suspend fun publishWithContext(event: BotEvent, context: QqReplyContext?) {
        try {
            if (context == null) {
                eventBus.publish(event)
            } else {
                withContext(context) { eventBus.publish(event) }
            }
            logger.debug("发布官方 Bot 事件：{}", event.javaClass.simpleName)
        } catch (t: Throwable) {
            logger.error("发布官方 Bot 事件失败：{}", event.javaClass.simpleName, t)
        }
    }

    private companion object {
        private const val MAX_SEEN_MESSAGES: Int = 4096
    }
}
