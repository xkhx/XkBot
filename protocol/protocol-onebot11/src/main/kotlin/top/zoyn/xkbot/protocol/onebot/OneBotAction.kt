package top.zoyn.xkbot.protocol.onebot

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import top.zoyn.xkbot.api.bot.GroupHonorType
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.protocol.ProtocolAction

/** OneBot v11 动作。`R` 是该动作期待的返回 JSON 类型，第一版直接用 [JsonElement]。 */
public sealed interface OneBotAction<R : Any> : ProtocolAction<R> {
    /** OneBot 动作名，例如 `send_group_msg`。 */
    public val action: String

    /** 序列化为 OneBot 协议要求的 `params` JsonObject。 */
    public fun params(): JsonObject
}

// ---------------------------------------------------------------------------
// 消息发送
// ---------------------------------------------------------------------------

/** 发送群消息。 */
public data class SendGroupMsg(
    val groupId: Long,
    val message: Message,
) : OneBotAction<JsonElement> {
    override val action: String = "send_group_msg"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("message", MessageCodec.encodeArray(message))
    }
}

/** 发送私聊消息。 */
public data class SendPrivateMsg(
    val userId: Long,
    val message: Message,
) : OneBotAction<JsonElement> {
    override val action: String = "send_private_msg"
    override fun params(): JsonObject = buildJsonObject {
        put("user_id", userId)
        put("message", MessageCodec.encodeArray(message))
    }
}

/** 统一发送消息；[messageType] 为 `group` 时按群号发送，否则按用户号发送。 */
public data class SendMsg(
    val messageType: String,
    val targetId: Long,
    val message: Message,
) : OneBotAction<JsonElement> {
    override val action: String = "send_msg"
    override fun params(): JsonObject = buildJsonObject {
        put("message_type", messageType)
        if (messageType == "group") put("group_id", targetId) else put("user_id", targetId)
        put("message", MessageCodec.encodeArray(message))
    }
}

/** 给好友点赞（每日有上限）。[times] 取值 1-10。 */
public data class SendLike(
    val userId: Long,
    val times: Int = 1,
) : OneBotAction<JsonElement> {
    override val action: String = "send_like"
    override fun params(): JsonObject = buildJsonObject {
        put("user_id", userId)
        put("times", times)
    }
}

/** 撤回消息（统一群 / 私聊）。 */
public data class DeleteMsg(
    val messageId: String,
) : OneBotAction<JsonElement> {
    override val action: String = "delete_msg"
    override fun params(): JsonObject = buildJsonObject {
        put("message_id", messageId)
    }
}

// ---------------------------------------------------------------------------
// 群管理
// ---------------------------------------------------------------------------

/** 群禁言。[durationSeconds] = 0 表示解禁；[userId] = 0 在 OneBot 协议里行为未定义，请走 [SetGroupWholeBan]。 */
public data class SetGroupBan(
    val groupId: Long,
    val userId: Long,
    val durationSeconds: Long,
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_ban"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("user_id", userId)
        put("duration", durationSeconds)
    }
}

/** 全员禁言开关。 */
public data class SetGroupWholeBan(
    val groupId: Long,
    val enable: Boolean,
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_whole_ban"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("enable", enable)
    }
}

/** 踢出群成员。 */
public data class SetGroupKick(
    val groupId: Long,
    val userId: Long,
    val rejectAddRequest: Boolean = false,
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_kick"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("user_id", userId)
        put("reject_add_request", rejectAddRequest)
    }
}

public data class SetGroupAdmin(
    val groupId: Long,
    val userId: Long,
    val enable: Boolean = true,
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_admin"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("user_id", userId)
        put("enable", enable)
    }
}

public data class SetGroupCard(
    val groupId: Long,
    val userId: Long,
    val card: String = "",
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_card"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("user_id", userId)
        put("card", card)
    }
}

public data class SetGroupName(
    val groupId: Long,
    val groupName: String,
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_name"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("group_name", groupName)
    }
}

public data class SetGroupLeave(
    val groupId: Long,
    val dismiss: Boolean = false,
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_leave"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("is_dismiss", dismiss)
    }
}

public data class SetGroupSpecialTitle(
    val groupId: Long,
    val userId: Long,
    val specialTitle: String = "",
    val durationSeconds: Long = -1,
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_special_title"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("user_id", userId)
        put("special_title", specialTitle)
        put("duration", durationSeconds)
    }
}

public data class SetGroupAnonymous(
    val groupId: Long,
    val enable: Boolean = true,
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_anonymous"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("enable", enable)
    }
}

public data class SetGroupAnonymousBan(
    val groupId: Long,
    val flag: String,
    val durationSeconds: Long,
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_anonymous_ban"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("flag", flag)
        put("duration", durationSeconds)
    }
}

// ---------------------------------------------------------------------------
// 信息查询
// ---------------------------------------------------------------------------

/** 查询机器人自身登录信息。 */
public data object GetLoginInfo : OneBotAction<JsonElement> {
    override val action: String = "get_login_info"
    override fun params(): JsonObject = buildJsonObject {}
}

/** 查询单个群成员信息。 */
public data class GetGroupMemberInfo(
    val groupId: Long,
    val userId: Long,
    val noCache: Boolean = false,
) : OneBotAction<JsonElement> {
    override val action: String = "get_group_member_info"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("user_id", userId)
        put("no_cache", noCache)
    }
}

/** 查询群成员列表。 */
public data class GetGroupMemberList(
    val groupId: Long,
) : OneBotAction<JsonElement> {
    override val action: String = "get_group_member_list"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
    }
}

/** 查询当前 Bot 加入的所有群。 */
public data object GetGroupList : OneBotAction<JsonElement> {
    override val action: String = "get_group_list"
    override fun params(): JsonObject = buildJsonObject {}
}

public data class GetGroupInfo(
    val groupId: Long,
    val noCache: Boolean = false,
) : OneBotAction<JsonElement> {
    override val action: String = "get_group_info"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("no_cache", noCache)
    }
}

public data object GetFriendList : OneBotAction<JsonElement> {
    override val action: String = "get_friend_list"
    override fun params(): JsonObject = buildJsonObject {}
}

public data class GetStrangerInfo(
    val userId: Long,
    val noCache: Boolean = false,
) : OneBotAction<JsonElement> {
    override val action: String = "get_stranger_info"
    override fun params(): JsonObject = buildJsonObject {
        put("user_id", userId)
        put("no_cache", noCache)
    }
}

public data class GetForwardMsg(
    val id: String,
) : OneBotAction<JsonElement> {
    override val action: String = "get_forward_msg"
    override fun params(): JsonObject = buildJsonObject {
        put("id", id)
    }
}

public data class GetGroupHonorInfo(
    val groupId: Long,
    val type: GroupHonorType = GroupHonorType.ALL,
) : OneBotAction<JsonElement> {
    override val action: String = "get_group_honor_info"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("type", type.raw)
    }
}

/** 根据 message_id 查询消息详情。 */
public data class GetMsg(
    val messageId: String,
) : OneBotAction<JsonElement> {
    override val action: String = "get_msg"
    override fun params(): JsonObject = buildJsonObject {
        put("message_id", messageId)
    }
}

public data class GetImage(
    val file: String,
) : OneBotAction<JsonElement> {
    override val action: String = "get_image"
    override fun params(): JsonObject = buildJsonObject { put("file", file) }
}

public data class GetRecord(
    val file: String,
    val outFormat: String,
) : OneBotAction<JsonElement> {
    override val action: String = "get_record"
    override fun params(): JsonObject = buildJsonObject {
        put("file", file)
        put("out_format", outFormat)
    }
}

public data object CanSendImage : OneBotAction<JsonElement> {
    override val action: String = "can_send_image"
    override fun params(): JsonObject = buildJsonObject {}
}

public data object CanSendRecord : OneBotAction<JsonElement> {
    override val action: String = "can_send_record"
    override fun params(): JsonObject = buildJsonObject {}
}

public data object GetStatus : OneBotAction<JsonElement> {
    override val action: String = "get_status"
    override fun params(): JsonObject = buildJsonObject {}
}

public data object GetVersionInfo : OneBotAction<JsonElement> {
    override val action: String = "get_version_info"
    override fun params(): JsonObject = buildJsonObject {}
}

public data object CleanCache : OneBotAction<JsonElement> {
    override val action: String = "clean_cache"
    override fun params(): JsonObject = buildJsonObject {}
}

// ---------------------------------------------------------------------------
// 请求处理
// ---------------------------------------------------------------------------

/** 处理加好友请求。 */
public data class SetFriendAddRequest(
    val flag: String,
    val approve: Boolean,
    val remark: String? = null,
) : OneBotAction<JsonElement> {
    override val action: String = "set_friend_add_request"
    override fun params(): JsonObject = buildJsonObject {
        put("flag", flag)
        put("approve", approve)
        if (remark != null) put("remark", remark)
    }
}

/** 处理加群请求 / 邀请。`subType` 是 OneBot 原始字符串: `add` 或 `invite`。 */
public data class SetGroupAddRequest(
    val flag: String,
    val subType: String,
    val approve: Boolean,
    val reason: String? = null,
) : OneBotAction<JsonElement> {
    override val action: String = "set_group_add_request"
    override fun params(): JsonObject = buildJsonObject {
        put("flag", flag)
        put("sub_type", subType)
        put("approve", approve)
        if (reason != null) put("reason", reason)
    }
}

// ---------------------------------------------------------------------------
// 合并转发
// ---------------------------------------------------------------------------

/** 发送群合并转发消息。 */
public data class SendGroupForwardMsg(
    val groupId: Long,
    val nodes: List<top.zoyn.xkbot.api.bot.ForwardNode>,
) : OneBotAction<JsonElement> {
    override val action: String = "send_group_forward_msg"
    override fun params(): JsonObject = buildJsonObject {
        put("group_id", groupId)
        put("messages", encodeForwardNodes(nodes))
    }
}

/** 发送私聊合并转发消息。 */
public data class SendPrivateForwardMsg(
    val userId: Long,
    val nodes: List<top.zoyn.xkbot.api.bot.ForwardNode>,
) : OneBotAction<JsonElement> {
    override val action: String = "send_private_forward_msg"
    override fun params(): JsonObject = buildJsonObject {
        put("user_id", userId)
        put("messages", encodeForwardNodes(nodes))
    }
}

private fun encodeForwardNodes(nodes: List<top.zoyn.xkbot.api.bot.ForwardNode>): kotlinx.serialization.json.JsonArray {
    return kotlinx.serialization.json.buildJsonArray {
        for (node in nodes) {
            add(buildJsonObject {
                put("type", "node")
                put("data", buildJsonObject {
                    put("user_id", node.userId.toString())
                    put("nickname", node.nickname)
                    put("content", MessageCodec.encodeArray(node.content))
                })
            })
        }
    }
}
