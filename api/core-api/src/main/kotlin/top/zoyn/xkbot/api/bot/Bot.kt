package top.zoyn.xkbot.api.bot

import top.zoyn.xkbot.api.message.Message

/**
 * Bot 主动动作失败异常。
 *
 * 用于协议层已经收到上游响应、但响应表示业务失败的场景。例如 OneBot v11 返回
 * `{"status":"failed","retcode":...,"wording":"..."}`。连接断开 / echo 超时等底层问题
 * 仍可能抛出对应的网络或协程异常。
 *
 * @property action 协议动作名，如 `send_group_forward_msg`
 * @property status 协议响应状态，如 `failed`
 * @property retcode 协议错误码字符串
 * @property oneBotMessage OneBot 响应中的 `message` 字段
 * @property wording OneBot 响应中的 `wording` 字段，通常是对人更友好的描述
 */
public class BotActionException(
    message: String,
    public val action: String? = null,
    public val status: String? = null,
    public val retcode: String? = null,
    public val oneBotMessage: String? = null,
    public val wording: String? = null,
) : RuntimeException(message)

/**
 * 单个连接到上游协议（如 OneBot）的机器人实例。
 */
public interface Bot {
    /** 平台 ID，例如 QQ 号。 */
    public val id: Long

    /** 协议来源标识，例如 `onebot11`。 */
    public val platform: String

    /** 主动操作通道。 */
    public val client: BotClient
}

/**
 * 机器人主动操作接口。
 *
 * 协议实现负责把这些调用翻译为对应平台动作。
 *
 * 兼容性策略: 所有方法都给 default 实现 throw [UnsupportedOperationException]，
 * 这样: 
 * - 现有协议实现（如 [top.zoyn.xkbot.protocol.onebot.OneBotForwardWsClient] 内部的 OneBotBotClient）
 *   按需覆盖
 * - 不支持某能力的实现（NoopBotClient / 测试 stub）落在 default 上即可
 * - 后续接口扩展不破坏现有调用方
 */
public interface BotClient {
    // -- 消息发送 --

    public suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt
    public suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt

    /** 便捷文本重载。 */
    public suspend fun sendPrivateMessage(userId: Long, message: String): MessageReceipt =
        sendPrivateMessage(userId, Message.text(message))

    public suspend fun sendGroupMessage(groupId: Long, message: String): MessageReceipt =
        sendGroupMessage(groupId, Message.text(message))

    // -- 信息查询 --

    /** 查询机器人自身登录信息。 */
    public suspend fun getLoginInfo(): BotLoginInfo =
        throw UnsupportedOperationException("当前 BotClient 不支持 getLoginInfo")

    /** 查询群成员信息。底层 retcode 非 ok 时返回 null。 */
    public suspend fun getGroupMemberInfo(
        groupId: Long,
        userId: Long,
        noCache: Boolean = false,
    ): GroupMemberInfo? =
        throw UnsupportedOperationException("当前 BotClient 不支持 getGroupMemberInfo")

    /** 查询群成员列表。 */
    public suspend fun getGroupMemberList(groupId: Long): List<GroupMemberInfo> =
        throw UnsupportedOperationException("当前 BotClient 不支持 getGroupMemberList")

    /**
     * 查询当前 Bot 已加入的群列表。
     *
     * 对应 OneBot v11 `get_group_list`。底层失败 / 协议未实现 / 返回非数组时返回空列表，
     * 不抛异常，便于 Web 控制台等只读场景直接渲染。
     */
    public suspend fun getGroupList(): List<GroupInfo> =
        throw UnsupportedOperationException("当前 BotClient 不支持 getGroupList")

    /** 根据 messageId 查询消息详情（内容、发送者等）。查询失败返回 null。 */
    public suspend fun getMessage(messageId: String): MessageDetail? =
        throw UnsupportedOperationException("当前 BotClient 不支持 getMessage")

    // -- 管理动作 --

    /** 撤回消息。失败时只打 warn 日志，不抛异常（撤回失败常见且非致命）。 */
    public suspend fun deleteMessage(messageId: String): Unit =
        throw UnsupportedOperationException("当前 BotClient 不支持 deleteMessage")

    /**
     * 群禁言。
     *
     * - [durationSeconds] = 0 表示解禁
     * - [userId] = 0 不会触发全员禁言，请走 [setGroupWholeBan]
     */
    public suspend fun setGroupBan(groupId: Long, userId: Long, durationSeconds: Long): Unit =
        throw UnsupportedOperationException("当前 BotClient 不支持 setGroupBan")

    public suspend fun setGroupKick(
        groupId: Long,
        userId: Long,
        rejectAddRequest: Boolean = false,
    ): Unit =
        throw UnsupportedOperationException("当前 BotClient 不支持 setGroupKick")

    public suspend fun setGroupWholeBan(groupId: Long, enable: Boolean): Unit =
        throw UnsupportedOperationException("当前 BotClient 不支持 setGroupWholeBan")

    // -- 请求处理（给 RequestEvent.accept/reject 用） --

    /** 处理加好友请求。`remark` 仅在 [approve] = true 时有意义。 */
    public suspend fun handleFriendRequest(
        flag: String,
        approve: Boolean,
        remark: String? = null,
    ): Unit =
        throw UnsupportedOperationException("当前 BotClient 不支持 handleFriendRequest")

    /**
     * 处理加群请求 / 邀请。
     *
     * @param subType OneBot 原始字符串: `add` 或 `invite`
     */
    public suspend fun handleGroupRequest(
        flag: String,
        subType: String,
        approve: Boolean,
        reason: String? = null,
    ): Unit =
        throw UnsupportedOperationException("当前 BotClient 不支持 handleGroupRequest")

    // -- 合并转发 --

    /**
     * 发送群合并转发消息。
     *
     * @param groupId 目标群号
     * @param nodes 转发节点列表，每个节点包含发送者信息和消息内容
     * @throws BotActionException 协议返回业务失败时抛出（例如 OneBot `status=failed`）
     */
    public suspend fun sendGroupForwardMsg(groupId: Long, nodes: List<ForwardNode>): Unit =
        throw UnsupportedOperationException("当前 BotClient 不支持 sendGroupForwardMsg")

    /**
     * 发送私聊合并转发消息。
     *
     * @param userId 目标用户
     * @param nodes 转发节点列表
     * @throws BotActionException 协议返回业务失败时抛出（例如 OneBot `status=failed`）
     */
    public suspend fun sendPrivateForwardMsg(userId: Long, nodes: List<ForwardNode>): Unit =
        throw UnsupportedOperationException("当前 BotClient 不支持 sendPrivateForwardMsg")
}

/**
 * 消息发送回执；底层实现可能暂时无法提供 messageId。
 */
public data class MessageReceipt(
    public val messageId: String? = null,
)

// ---------------------------------------------------------------------------
// BotClient 查询返回的数据模型
// ---------------------------------------------------------------------------

/** 机器人自身登录信息。 */
public data class BotLoginInfo(
    public val userId: Long,
    public val nickname: String,
)

/**
 * 群基础信息快照。
 *
 * 字段对应 OneBot v11 `get_group_list` 单条数据。可选字段缺失时填空字符串 / 0，避免
 * 调用方频繁判 null。
 */
public data class GroupInfo(
    public val groupId: Long,
    /** 群名片，缺失填空字符串。 */
    public val groupName: String,
    public val memberCount: Int = 0,
    public val maxMemberCount: Int = 0,
)

/**
 * 群成员信息快照。
 *
 * 字段对应 OneBot v11 `get_group_member_info`。可选字段缺失时填空字符串 / 0，
 * 而不是 null，便于使用方少写 null 判断。
 */
public data class GroupMemberInfo(
    public val groupId: Long,
    public val userId: Long,
    public val nickname: String,
    /** 群名片，空字符串表示无。 */
    public val card: String,
    public val role: Role,
    public val joinTime: Long,
    public val lastSentTime: Long,
    /** 专属头衔，空字符串表示无。 */
    public val titleSpecial: String,
) {
    public enum class Role(public val raw: String) {
        OWNER("owner"), ADMIN("admin"), MEMBER("member"), UNKNOWN("");

        public companion object {
            public fun fromRaw(raw: String?): Role = values().firstOrNull { it.raw == raw } ?: UNKNOWN
        }
    }
}

/**
 * 合并转发消息的单个节点。
 *
 * 对应 OneBot v11 `send_group_forward_msg` / `send_private_forward_msg` 的 node 结构。
 *
 * @param userId 发送者 QQ（显示用，不需要是真实用户）
 * @param nickname 发送者昵称（显示用）
 * @param content 该节点的消息内容
 */
public data class ForwardNode(
    public val userId: Long,
    public val nickname: String,
    public val content: Message,
)

/**
 * 消息详情。通过 [BotClient.getMessage] 查询获得。
 *
 * 对应 OneBot v11 `get_msg` 返回的 data 字段。
 */
public data class MessageDetail(
    /** 消息 ID。 */
    public val messageId: String,
    /** 真实发送者 QQ。 */
    public val senderId: Long,
    /** 发送时间（Unix 秒）。 */
    public val time: Long,
    /** 消息内容。 */
    public val message: Message,
    /** 消息类型: `"group"` 或 `"private"`。 */
    public val messageType: String,
    /** 发送者昵称。 */
    public val senderNickname: String = "",
)
