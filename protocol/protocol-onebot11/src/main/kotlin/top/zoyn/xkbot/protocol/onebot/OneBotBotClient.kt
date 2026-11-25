package top.zoyn.xkbot.protocol.onebot

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotActionException
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.BotLoginInfo
import top.zoyn.xkbot.api.bot.BotRuntimeStatus
import top.zoyn.xkbot.api.bot.CurrentTalkativeHonor
import top.zoyn.xkbot.api.bot.FileResource
import top.zoyn.xkbot.api.bot.ForwardMessage
import top.zoyn.xkbot.api.bot.FriendInfo
import top.zoyn.xkbot.api.bot.GroupHonorInfo
import top.zoyn.xkbot.api.bot.GroupHonorMember
import top.zoyn.xkbot.api.bot.GroupHonorType
import top.zoyn.xkbot.api.bot.GroupInfo
import top.zoyn.xkbot.api.bot.GroupMemberInfo
import top.zoyn.xkbot.api.bot.MessageDetail
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.bot.OneBotVersionInfo
import top.zoyn.xkbot.api.bot.StrangerInfo
import top.zoyn.xkbot.api.message.Message

/**
 * 正向 / 反向 WS 共用的 [BotClient]: 把 [BotClient] 调用翻译为 [OneBotAction]，
 * 通过 [sender] 钩子送到具体连接（正向是 `OneBotForwardWsClient.sendAction`，
 * 反向是对应入站会话的 sendAction）。
 *
 * 拆开 sender 钩子是为了让反向 WS 每条入站连接也能复用同一份解析逻辑。
 */
internal class OneBotBotClient(
    private val sender: OneBotActionSender,
    /** 发送结果观察者；null 不统计。 */
    private val sendObserver: SendObserver? = null,
    /** 当前连接握手得到的 selfId（未握手为 0），用于 [sendObserver] 归属。 */
    private val selfIdProvider: () -> Long = { 0L },
    /** 框架级富字段发送观察者（聊天历史用）；null 不记录。 */
    private val messageObserver: top.zoyn.xkbot.api.bot.MessageSendObserver? = null,
) : BotClient {
    private val logger = LoggerFactory.getLogger(OneBotBotClient::class.java)
    private val chatLogger = LoggerFactory.getLogger("Chat")

    /**
     * 发出一个发送类动作并把结果报告给 [sendObserver]。异常原样抛出（先计为失败）；
     * 普通协程取消不计数，超时（[kotlinx.coroutines.TimeoutCancellationException]）计为失败。
     */
    private suspend fun observedSend(action: OneBotAction<*>): JsonObject? {
        val resp = try {
            sender.sendAction(action) as? JsonObject
        } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
            reportSend(action.action, false)
            throw t
        } catch (t: kotlinx.coroutines.CancellationException) {
            throw t
        } catch (t: Throwable) {
            reportSend(action.action, false)
            throw t
        }
        reportSend(action.action, isOk(resp))
        return resp
    }

    private fun reportSend(action: String, ok: Boolean) {
        val observer = sendObserver ?: return
        runCatching { observer.onSend(runCatching(selfIdProvider).getOrDefault(0L), action, ok) }
    }

    /**
     * 把一次**实际发送**的结果报告给框架级观察者（聊天历史用）。
     *
     * 只有拿到上游响应、且业务状态为 ok 时才记为 `CONFIRMED`；明确失败记 `FAILED`；
     * 没有响应（超时/网络异常）由调用方在 catch 中处理，此处不猜。
     */
    private suspend fun notifySent(
        action: String,
        conversationType: String,
        conversationId: Long,
        message: Message,
        resp: JsonObject?,
    ) {
        val observer = messageObserver ?: return
        // resp 为空说明调用没拿到响应（超时/连接中断）：既不能算成功也不能算失败
        val status = when {
            resp == null -> top.zoyn.xkbot.api.bot.SendResultStatus.UNKNOWN
            isOk(resp) -> top.zoyn.xkbot.api.bot.SendResultStatus.CONFIRMED
            else -> top.zoyn.xkbot.api.bot.SendResultStatus.FAILED
        }
        top.zoyn.xkbot.api.bot.notifySendObserver(
            observer,
            top.zoyn.xkbot.api.bot.SentMessage(
                platform = "onebot11",
                botId = runCatching(selfIdProvider).getOrDefault(0L),
                conversationType = conversationType,
                conversationId = conversationId.toString(),
                message = message,
                messageId = resp?.let { extractMessageId(it) },
                confirmedAt = System.currentTimeMillis(),
                status = status,
                action = action,
            ),
        )
    }

    override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt {
        val resp = try {
            observedSend(SendPrivateMsg(userId, message))
        } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
            // 超时可能已经送达：标记"未知"，不猜成功也不猜失败，更不自动重发
            notifySent("send_private_msg", "private", userId, message, null)
            throw t
        }
        warnIfFailed(resp, "send_private_msg user=$userId")
        chatLogger.info("[OneBot][Private] Bot -> {}: {}", userId, message.toLogString())
        notifySent("send_private_msg", "private", userId, message, resp)
        return MessageReceipt(extractMessageId(resp))
    }

    override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt {
        val resp = try {
            observedSend(SendGroupMsg(groupId, message))
        } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
            notifySent("send_group_msg", "group", groupId, message, null)
            throw t
        }
        warnIfFailed(resp, "send_group_msg group=$groupId")
        chatLogger.info("[OneBot][Group:{}] Bot: {}", groupId, message.toLogString())
        notifySent("send_group_msg", "group", groupId, message, resp)
        return MessageReceipt(extractMessageId(resp))
    }

    override suspend fun sendMessage(messageType: String, targetId: Long, message: Message): MessageReceipt {
        val conversationType = if (messageType == "group") "group" else "private"
        val resp = try {
            observedSend(SendMsg(messageType, targetId, message))
        } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
            notifySent("send_msg", conversationType, targetId, message, null)
            throw t
        }
        warnIfFailed(resp, "send_msg type=$messageType target=$targetId")
        if (messageType == "group") {
            chatLogger.info("[OneBot][Group:{}] Bot: {}", targetId, message.toLogString())
        } else {
            chatLogger.info("[OneBot][Private] Bot -> {}: {}", targetId, message.toLogString())
        }
        notifySent("send_msg", conversationType, targetId, message, resp)
        return MessageReceipt(extractMessageId(resp))
    }

    override suspend fun sendLike(userId: Long, times: Int) {
        val resp = sender.sendAction(SendLike(userId, times)) as? JsonObject
        warnIfFailed(resp, "send_like user=$userId times=$times")
    }

    override suspend fun deleteMessage(messageId: String) {
        val resp = sender.sendAction(DeleteMsg(messageId)) as? JsonObject
        warnIfFailed(resp, "delete_msg id=$messageId")
    }

    override suspend fun setGroupBan(groupId: Long, userId: Long, durationSeconds: Long) {
        val resp = sender.sendAction(SetGroupBan(groupId, userId, durationSeconds)) as? JsonObject
        warnIfFailed(resp, "set_group_ban group=$groupId user=$userId duration=$durationSeconds")
    }

    override suspend fun setGroupKick(groupId: Long, userId: Long, rejectAddRequest: Boolean) {
        val resp = sender.sendAction(SetGroupKick(groupId, userId, rejectAddRequest)) as? JsonObject
        warnIfFailed(resp, "set_group_kick group=$groupId user=$userId")
    }

    override suspend fun setGroupWholeBan(groupId: Long, enable: Boolean) {
        val resp = sender.sendAction(SetGroupWholeBan(groupId, enable)) as? JsonObject
        warnIfFailed(resp, "set_group_whole_ban group=$groupId enable=$enable")
    }

    override suspend fun setGroupAdmin(groupId: Long, userId: Long, enable: Boolean) {
        val resp = sender.sendAction(SetGroupAdmin(groupId, userId, enable)) as? JsonObject
        warnIfFailed(resp, "set_group_admin group=$groupId user=$userId enable=$enable")
    }

    override suspend fun setGroupCard(groupId: Long, userId: Long, card: String) {
        val resp = sender.sendAction(SetGroupCard(groupId, userId, card)) as? JsonObject
        warnIfFailed(resp, "set_group_card group=$groupId user=$userId")
    }

    override suspend fun setGroupName(groupId: Long, groupName: String) {
        val resp = sender.sendAction(SetGroupName(groupId, groupName)) as? JsonObject
        warnIfFailed(resp, "set_group_name group=$groupId")
    }

    override suspend fun leaveGroup(groupId: Long, dismiss: Boolean) {
        val resp = sender.sendAction(SetGroupLeave(groupId, dismiss)) as? JsonObject
        warnIfFailed(resp, "set_group_leave group=$groupId dismiss=$dismiss")
    }

    override suspend fun setGroupSpecialTitle(groupId: Long, userId: Long, specialTitle: String, durationSeconds: Long) {
        val resp = sender.sendAction(SetGroupSpecialTitle(groupId, userId, specialTitle, durationSeconds)) as? JsonObject
        warnIfFailed(resp, "set_group_special_title group=$groupId user=$userId")
    }

    override suspend fun setGroupAnonymous(groupId: Long, enable: Boolean) {
        val resp = sender.sendAction(SetGroupAnonymous(groupId, enable)) as? JsonObject
        warnIfFailed(resp, "set_group_anonymous group=$groupId enable=$enable")
    }

    override suspend fun setGroupAnonymousBan(groupId: Long, flag: String, durationSeconds: Long) {
        val resp = sender.sendAction(SetGroupAnonymousBan(groupId, flag, durationSeconds)) as? JsonObject
        warnIfFailed(resp, "set_group_anonymous_ban group=$groupId duration=$durationSeconds")
    }

    /** 处理加好友请求。上游返回失败（如 flag 已过期）时抛 [BotActionException]，便于调用方区分成败。 */
    override suspend fun handleFriendRequest(flag: String, approve: Boolean, remark: String?) {
        val resp = sender.sendAction(SetFriendAddRequest(flag, approve, remark)) as? JsonObject
        requireOk(resp, "set_friend_add_request flag=$flag approve=$approve", "set_friend_add_request")
    }

    /** 处理加群请求 / 邀请。上游返回失败时抛 [BotActionException]。 */
    override suspend fun handleGroupRequest(
        flag: String,
        subType: String,
        approve: Boolean,
        reason: String?,
    ) {
        val resp = sender.sendAction(SetGroupAddRequest(flag, subType, approve, reason)) as? JsonObject
        requireOk(resp, "set_group_add_request flag=$flag subType=$subType approve=$approve", "set_group_add_request")
    }

    override suspend fun sendGroupForwardMsg(groupId: Long, nodes: List<top.zoyn.xkbot.api.bot.ForwardNode>) {
        val resp = observedSend(SendGroupForwardMsg(groupId, nodes))
        requireOk(resp, "send_group_forward_msg group=$groupId nodes=${nodes.size}", "send_group_forward_msg")
        notifyForwardSent("send_group_forward_msg", "group", groupId, nodes, resp)
    }

    override suspend fun sendPrivateForwardMsg(userId: Long, nodes: List<top.zoyn.xkbot.api.bot.ForwardNode>) {
        val resp = observedSend(SendPrivateForwardMsg(userId, nodes))
        requireOk(resp, "send_private_forward_msg user=$userId nodes=${nodes.size}", "send_private_forward_msg")
        notifyForwardSent("send_private_forward_msg", "private", userId, nodes, resp)
    }

    /**
     * 合并转发是"一条可引用的转发消息"，节点内部的作者与内容属于被引用内容，
     * 因此只把最外层的转发消息记为一条出站记录，不当作节点作者的新群发言。
     */
    private suspend fun notifyForwardSent(
        action: String,
        conversationType: String,
        conversationId: Long,
        nodes: List<top.zoyn.xkbot.api.bot.ForwardNode>,
        resp: JsonObject?,
    ) {
        val content = top.zoyn.xkbot.api.message.Message.text("[合并转发] ${nodes.size} 条")
        notifySent(action, conversationType, conversationId, content, resp)
    }

    override suspend fun getLoginInfo(): BotLoginInfo {
        val resp = sender.sendAction(GetLoginInfo) as? JsonObject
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
        val resp = sender.sendAction(GetGroupMemberInfo(groupId, userId, noCache)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_group_member_info group=$groupId user=$userId")
            return null
        }
        val data = resp?.get("data") as? JsonObject ?: return null
        return parseGroupMemberInfo(data)
    }

    override suspend fun getGroupMemberList(groupId: Long): List<GroupMemberInfo> {
        val resp = sender.sendAction(GetGroupMemberList(groupId)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_group_member_list group=$groupId")
            return emptyList()
        }
        val data = resp?.get("data") as? JsonArray ?: return emptyList()
        return data.mapNotNull { it as? JsonObject }.map(::parseGroupMemberInfo)
    }

    override suspend fun getGroupList(): List<GroupInfo> {
        val resp = sender.sendAction(GetGroupList) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_group_list")
            return emptyList()
        }
        val data = resp?.get("data") as? JsonArray ?: return emptyList()
        return data.mapNotNull { it as? JsonObject }.map(::parseGroupInfo)
    }

    override suspend fun getGroupInfo(groupId: Long, noCache: Boolean): GroupInfo? {
        val resp = sender.sendAction(GetGroupInfo(groupId, noCache)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_group_info group=$groupId")
            return null
        }
        val data = resp?.get("data") as? JsonObject ?: return null
        return parseGroupInfo(data)
    }

    override suspend fun getFriendList(): List<FriendInfo> {
        val resp = sender.sendAction(GetFriendList) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_friend_list")
            return emptyList()
        }
        val data = resp?.get("data") as? JsonArray ?: return emptyList()
        return data.mapNotNull { it as? JsonObject }.map(::parseFriendInfo)
    }

    override suspend fun getStrangerInfo(userId: Long, noCache: Boolean): StrangerInfo? {
        val resp = sender.sendAction(GetStrangerInfo(userId, noCache)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_stranger_info user=$userId")
            return null
        }
        val data = resp?.get("data") as? JsonObject ?: return null
        return parseStrangerInfo(data)
    }

    override suspend fun getForwardMessage(id: String): ForwardMessage? {
        val resp = sender.sendAction(GetForwardMsg(id)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_forward_msg id=$id")
            return null
        }
        val data = resp?.get("data") as? JsonObject ?: return null
        return ForwardMessage(MessageCodec.decodeStringOrArray(data["message"]))
    }

    override suspend fun getGroupHonorInfo(groupId: Long, type: GroupHonorType): GroupHonorInfo? {
        val resp = sender.sendAction(GetGroupHonorInfo(groupId, type)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_group_honor_info group=$groupId type=${type.raw}")
            return null
        }
        val data = resp?.get("data") as? JsonObject ?: return null
        return parseGroupHonorInfo(data)
    }

    override suspend fun getMessage(messageId: String): MessageDetail? {
        val resp = sender.sendAction(GetMsg(messageId)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_msg id=$messageId")
            return null
        }
        val data = resp?.get("data") as? JsonObject ?: return null
        val message = MessageCodec.decodeStringOrArray(data["message"])
        val sender = data["sender"] as? JsonObject
        return MessageDetail(
            messageId = data.string("message_id") ?: messageId,
            senderId = (data["sender"]?.let { (it as? JsonObject)?.get("user_id") } as? JsonPrimitive)
                ?.content?.toLongOrNull()
                ?: data.long("user_id")
                ?: 0L,
            time = data.long("time") ?: 0L,
            message = message,
            messageType = data.string("message_type") ?: "unknown",
            senderNickname = sender?.string("nickname").orEmpty(),
        )
    }

    override suspend fun getImage(file: String): FileResource? {
        val resp = sender.sendAction(GetImage(file)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_image file=$file")
            return null
        }
        return parseFileResource(resp?.get("data") as? JsonObject)
    }

    override suspend fun getRecord(file: String, outFormat: String): FileResource? {
        val resp = sender.sendAction(GetRecord(file, outFormat)) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_record file=$file outFormat=$outFormat")
            return null
        }
        return parseFileResource(resp?.get("data") as? JsonObject)
    }

    override suspend fun canSendImage(): Boolean {
        val resp = sender.sendAction(CanSendImage) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "can_send_image")
            return false
        }
        return (resp?.get("data") as? JsonObject)?.boolean("yes") ?: false
    }

    override suspend fun canSendRecord(): Boolean {
        val resp = sender.sendAction(CanSendRecord) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "can_send_record")
            return false
        }
        return (resp?.get("data") as? JsonObject)?.boolean("yes") ?: false
    }

    override suspend fun getStatus(): BotRuntimeStatus? {
        val resp = sender.sendAction(GetStatus) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_status")
            return null
        }
        val data = resp?.get("data") as? JsonObject ?: return null
        return BotRuntimeStatus(
            online = data.boolean("online"),
            good = data.boolean("good"),
            raw = data.toPrimitiveStringMap(),
        )
    }

    override suspend fun getVersionInfo(): OneBotVersionInfo? {
        val resp = sender.sendAction(GetVersionInfo) as? JsonObject
        if (!isOk(resp)) {
            warnIfFailed(resp, "get_version_info")
            return null
        }
        val data = resp?.get("data") as? JsonObject ?: return null
        return OneBotVersionInfo(
            appName = data.string("app_name") ?: "",
            appVersion = data.string("app_version") ?: "",
            protocolVersion = data.string("protocol_version") ?: "",
            raw = data.toPrimitiveStringMap(),
        )
    }

    override suspend fun cleanCache() {
        val resp = sender.sendAction(CleanCache) as? JsonObject
        warnIfFailed(resp, "clean_cache")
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

    private fun parseGroupInfo(data: JsonObject): GroupInfo = GroupInfo(
        groupId = data.long("group_id") ?: 0L,
        groupName = data.string("group_name") ?: "",
        memberCount = data.int("member_count") ?: 0,
        maxMemberCount = data.int("max_member_count") ?: 0,
    )

    private fun parseFriendInfo(data: JsonObject): FriendInfo = FriendInfo(
        userId = data.long("user_id") ?: 0L,
        nickname = data.string("nickname") ?: "",
        remark = data.string("remark") ?: "",
    )

    private fun parseStrangerInfo(data: JsonObject): StrangerInfo = StrangerInfo(
        userId = data.long("user_id") ?: 0L,
        nickname = data.string("nickname") ?: "",
        sex = data.string("sex") ?: "unknown",
        age = data.int("age") ?: 0,
    )

    private fun parseFileResource(data: JsonObject?): FileResource? {
        if (data == null) return null
        return FileResource(file = data.string("file") ?: "")
    }

    private fun parseGroupHonorInfo(data: JsonObject): GroupHonorInfo = GroupHonorInfo(
        groupId = data.long("group_id") ?: 0L,
        currentTalkative = (data["current_talkative"] as? JsonObject)?.let(::parseCurrentTalkativeHonor),
        talkativeList = parseHonorList(data["talkative_list"]),
        performerList = parseHonorList(data["performer_list"]),
        legendList = parseHonorList(data["legend_list"]),
        strongNewbieList = parseHonorList(data["strong_newbie_list"]),
        emotionList = parseHonorList(data["emotion_list"]),
    )

    private fun parseCurrentTalkativeHonor(data: JsonObject): CurrentTalkativeHonor = CurrentTalkativeHonor(
        userId = data.long("user_id") ?: 0L,
        nickname = data.string("nickname") ?: "",
        avatar = data.string("avatar") ?: "",
        dayCount = data.int("day_count") ?: 0,
    )

    private fun parseHonorList(element: JsonElement?): List<GroupHonorMember> =
        (element as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.map { data ->
                GroupHonorMember(
                    userId = data.long("user_id") ?: 0L,
                    nickname = data.string("nickname") ?: "",
                    avatar = data.string("avatar") ?: "",
                    description = data.string("description") ?: "",
                )
            }
            ?: emptyList()

    private fun isOk(resp: JsonObject?): Boolean {
        if (resp == null) return false
        val status = (resp["status"] as? JsonPrimitive)?.content ?: return false
        return status == "ok"
    }

    private fun warnIfFailed(resp: JsonObject?, ctx: String) {
        if (resp == null) return
        val failure = parseFailure(resp) ?: return
        logger.warn(
            "OneBot 动作失败 {} status={} retcode={} message={} wording={}",
            ctx, failure.status, failure.retcode, failure.message, failure.wording,
        )
    }

    private fun requireOk(resp: JsonObject?, ctx: String, action: String) {
        if (resp == null) {
            throw BotActionException(
                message = "OneBot 动作响应非 JsonObject: $ctx action=$action",
                action = action,
            )
        }
        val status = (resp["status"] as? JsonPrimitive)?.content
        if (status == null) {
            throw BotActionException(
                message = "OneBot 动作响应缺少 status: $ctx action=$action",
                action = action,
            )
        }
        if (status == "ok") return
        val failure = parseFailure(resp) ?: OneBotFailure(status, null, null, null)
        throw BotActionException(
            message = buildString {
                append("OneBot 动作失败 ").append(ctx)
                append(" status=").append(failure.status)
                if (failure.retcode != null) append(" retcode=").append(failure.retcode)
                if (failure.message != null) append(" message=").append(failure.message)
                if (failure.wording != null) append(" wording=").append(failure.wording)
            },
            action = action,
            status = failure.status,
            retcode = failure.retcode,
            oneBotMessage = failure.message,
            wording = failure.wording,
        )
    }

    private fun parseFailure(resp: JsonObject): OneBotFailure? {
        val status = (resp["status"] as? JsonPrimitive)?.content ?: return null
        if (status == "ok") return null
        // OneBot 协议失败响应里 retcode 表示错误码，wording 是对人友好的中文描述
        return OneBotFailure(
            status = status,
            retcode = (resp["retcode"] as? JsonPrimitive)?.content,
            message = (resp["message"] as? JsonPrimitive)?.content,
            wording = (resp["wording"] as? JsonPrimitive)?.content,
        )
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.content

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.content?.toLongOrNull()

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun JsonObject.boolean(key: String): Boolean? = when ((this[key] as? JsonPrimitive)?.content?.lowercase()) {
        "true", "1", "yes" -> true
        "false", "0", "no" -> false
        else -> null
    }

    private fun JsonObject.toPrimitiveStringMap(): Map<String, String> =
        entries.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.content?.let { key to it }
        }.toMap()

    private data class OneBotFailure(
        val status: String,
        val retcode: String?,
        val message: String?,
        val wording: String?,
    )

    private fun extractMessageId(resp: JsonObject?): String? {
        val data = resp?.get("data") as? JsonObject ?: return null
        return (data["message_id"] as? JsonPrimitive)?.content
    }
}

/** OneBot Bot 的最小实现: id + client；platform 固定 `onebot11`。 */
internal class OneBotBot(
    override val id: Long,
    override val client: BotClient,
) : top.zoyn.xkbot.api.bot.Bot {
    override val platform: String = "onebot11"
}
