package top.zoyn.xkbot.api.qqbot

/**
 * 群管理专有能力。
 *
 * 这些调用没有对应的 `BotClient` 方法（`BotClient` 是跨协议接口，不能为单一协议追加方法），
 * 通过 `context.services` 取得实现后使用。
 *
 * 前提：机器人在目标是群管理员。官方在以下情况返回业务错误：
 * - `11253`：该接口仅白名单机器人可用
 * - `40062003`：无操作权限（机器人不是管理员，或目标是群主/管理员）
 */
public interface QqGroupAdmin {

    /** 查询群禁言状态（全员禁言规则 + 当前被禁言成员）。 */
    public suspend fun muteState(botId: Long, groupId: Long): QqMuteState?

    /**
     * 批量禁言 / 改期 / 解禁，单次不超过 20 人。
     *
     * 官方不允许对群主、管理员和机器人操作，这类目标会被服务端拒绝。
     */
    public suspend fun muteMembers(botId: Long, groupId: Long, operations: List<QqMuteOperation>)

    /** 拉取入群申请，`cursor` 为空表示第一页。 */
    public suspend fun joinRequests(
        botId: Long,
        groupId: Long,
        cursor: String? = null,
        limit: Int = 20,
    ): QqJoinRequestPage

    /**
     * 群黑名单操作，单次不超过 20 人。
     *
     * 官方限制：目标成员在群中时无法加入黑名单。
     *
     * @return 操作失败的成员数字 ID
     */
    public suspend fun blacklist(
        botId: Long,
        groupId: Long,
        add: Boolean,
        userIds: List<Long>,
    ): List<Long>

    /** 机器人在目标群内的状态（自身 openid、角色、是否允许主动推送、接收消息设置）。 */
    public suspend fun botState(botId: Long, groupId: Long): QqGroupBotState?
}

/** 单个成员的禁言操作。 */
public data class QqMuteOperation(
    public val userId: Long,
    public val operation: QqMuteOperationType,
    /** 到期时间（毫秒）；[QqMuteOperationType.DEL] 时忽略。 */
    public val expireAt: Long = 0L,
)

/** 禁言操作类型，对应官方 `op` 字段。 */
public enum class QqMuteOperationType(public val raw: String) {
    ADD("add"),
    UPDATE("update"),
    DEL("del"),
}

/** 群禁言状态。 */
public data class QqMuteState(
    /** 全员禁言模式：`none` / `always` / `schedule`。 */
    public val globalMode: String = "none",
    public val scheduleRules: List<QqMuteScheduleRule> = emptyList(),
    public val recurringRules: List<QqMuteRecurringRule> = emptyList(),
    public val members: List<QqMutedMember> = emptyList(),
)

/** 定时禁言规则。 */
public data class QqMuteScheduleRule(
    public val taskId: String,
    public val startAt: Long,
    public val endAt: Long,
    public val enabled: Boolean,
)

/** 周期禁言规则。 */
public data class QqMuteRecurringRule(
    public val taskId: String,
    /** 1 = 周一 … 7 = 周日。 */
    public val weekdays: List<Int> = emptyList(),
    /** `HH:mm`，北京时间。 */
    public val startTime: String = "",
    /** `HH:mm`；小于开始时间表示跨天。 */
    public val endTime: String = "",
    public val enabled: Boolean = false,
)

/** 当前处于禁言中的成员。 */
public data class QqMutedMember(
    public val userId: Long,
    public val openId: String,
    public val nickname: String?,
    public val unionOpenId: String?,
    public val expireAt: Long,
)

/** 入群申请列表的一页。 */
public data class QqJoinRequestPage(
    public val items: List<QqJoinRequestInfo> = emptyList(),
    /** 下一页游标，空字符串表示已到末页。 */
    public val nextCursor: String = "",
)

/** 一条入群申请。 */
public data class QqJoinRequestInfo(
    public val joinRequestId: String,
    public val userId: Long,
    public val openId: String,
    public val nickname: String?,
    public val applyAt: Long,
    public val applySource: String = "",
    public val invitedBy: String = "",
    public val riskTips: String = "",
    public val verifyMethod: String = "",
    public val verifyMessage: String = "",
    public val reviewQuestions: List<QqReviewQuestion> = emptyList(),
    public val isBot: Boolean = false,
)

/** 机器人在群内的状态。 */
public data class QqGroupBotState(
    public val memberOpenId: String,
    public val joinedAt: Long = 0L,
    public val allowProactiveMsg: Boolean = false,
    /** `all` / `only_mention` / `mention_and_context`。 */
    public val recvMsgSetting: String = "",
    /** `member` / `admin` / `owner`。 */
    public val memberRole: String = "",
)
