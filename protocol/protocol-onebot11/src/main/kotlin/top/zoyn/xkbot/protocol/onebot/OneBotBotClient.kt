package top.zoyn.xkbot.protocol.onebot

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotActionException
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.BotLoginInfo
import top.zoyn.xkbot.api.bot.GroupInfo
import top.zoyn.xkbot.api.bot.GroupMemberInfo
import top.zoyn.xkbot.api.bot.MessageDetail
import top.zoyn.xkbot.api.bot.MessageReceipt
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
) : BotClient {
    private val logger = LoggerFactory.getLogger(OneBotBotClient::class.java)
    private val chatLogger = LoggerFactory.getLogger("Chat")

    override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt {
        val resp = sender.sendAction(SendPrivateMsg(userId, message)) as? JsonObject
        warnIfFailed(resp, "send_private_msg user=$userId")
        chatLogger.info("[OneBot][Private] Bot -> {}: {}", userId, message.toLogString())
        return MessageReceipt(extractMessageId(resp))
    }

    override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt {
        val resp = sender.sendAction(SendGroupMsg(groupId, message)) as? JsonObject
        warnIfFailed(resp, "send_group_msg group=$groupId")
        chatLogger.info("[OneBot][Group:{}] Bot: {}", groupId, message.toLogString())
        return MessageReceipt(extractMessageId(resp))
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

    override suspend fun handleFriendRequest(flag: String, approve: Boolean, remark: String?) {
        val resp = sender.sendAction(SetFriendAddRequest(flag, approve, remark)) as? JsonObject
        warnIfFailed(resp, "set_friend_add_request flag=$flag approve=$approve")
    }

    override suspend fun handleGroupRequest(
        flag: String,
        subType: String,
        approve: Boolean,
        reason: String?,
    ) {
        val resp = sender.sendAction(SetGroupAddRequest(flag, subType, approve, reason)) as? JsonObject
        warnIfFailed(resp, "set_group_add_request flag=$flag subType=$subType approve=$approve")
    }

    override suspend fun sendGroupForwardMsg(groupId: Long, nodes: List<top.zoyn.xkbot.api.bot.ForwardNode>) {
        val resp = sender.sendAction(SendGroupForwardMsg(groupId, nodes)) as? JsonObject
        requireOk(resp, "send_group_forward_msg group=$groupId nodes=${nodes.size}", "send_group_forward_msg")
    }

    override suspend fun sendPrivateForwardMsg(userId: Long, nodes: List<top.zoyn.xkbot.api.bot.ForwardNode>) {
        val resp = sender.sendAction(SendPrivateForwardMsg(userId, nodes)) as? JsonObject
        requireOk(resp, "send_private_forward_msg user=$userId nodes=${nodes.size}", "send_private_forward_msg")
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
            messageId = (data["message_id"] as? JsonPrimitive)?.content ?: messageId,
            senderId = (data["sender"]?.let { (it as? JsonObject)?.get("user_id") } as? JsonPrimitive)
                ?.content?.toLongOrNull()
                ?: (data["user_id"] as? JsonPrimitive)?.content?.toLongOrNull()
                ?: 0L,
            time = (data["time"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
            message = message,
            messageType = (data["message_type"] as? JsonPrimitive)?.content ?: "unknown",
            senderNickname = (sender?.get("nickname") as? JsonPrimitive)?.content.orEmpty(),
        )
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
        groupId = (data["group_id"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
        groupName = (data["group_name"] as? JsonPrimitive)?.content.orEmpty(),
        memberCount = (data["member_count"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
        maxMemberCount = (data["max_member_count"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
    )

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
