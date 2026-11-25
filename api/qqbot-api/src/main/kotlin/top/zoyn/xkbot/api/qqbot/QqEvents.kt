package top.zoyn.xkbot.api.qqbot

import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.event.BotEvent
import top.zoyn.xkbot.api.message.Message

/**
 * 官方 Bot 专有的客户端能力。
 *
 * `BotClient` 是所有协议共用的接口，不能为官方 Bot 追加方法，因此官方独有能力通过本接口暴露，
 * 由官方 Bot 的客户端实现；调用方用 `bot.client as? QqInteractionSupport` 判断是否支持。
 */
public interface QqInteractionSupport {

    /**
     * 应答按钮类互动事件。
     *
     * 官方要求对按钮回调（type 11/12）做出应答，否则用户端会一直转圈。
     *
     * @param code 0 表示成功，非 0 为错误码
     */
    public suspend fun ackInteraction(interactionId: String, code: Int = 0)
}

/**
 * 按钮等互动事件（`INTERACTION_CREATE`）。
 *
 * @property interactionId 互动事件 ID，应答时需要
 * @property interactionType 官方 `type`：11 按钮、12 单聊快捷菜单、13 消息反馈、14 清空会话等
 * @property scene `c2c` / `group` / `guild`
 * @property userId 映射后的用户数字 ID；`guild` 场景可能为 null
 * @property groupId 映射后的群数字 ID；仅群场景有值
 * @property openId 原始用户 openid
 * @property groupOpenId 原始群 openid；仅群场景有值
 * @property buttonId 被点击的按钮 ID
 * @property buttonData 按钮携带的数据
 * @property messageId 按钮所在消息的 ID
 */
public data class QqInteractionEvent(
    override val bot: Bot,
    public val interactionId: String,
    public val interactionType: Int,
    public val scene: String,
    public val userId: Long?,
    public val groupId: Long?,
    public val openId: String,
    public val groupOpenId: String?,
    public val buttonId: String?,
    public val buttonData: Map<String, String>,
    public val messageId: String?,
    override val timestamp: Long = System.currentTimeMillis(),
) : BotEvent {

    private val ackState: java.util.concurrent.atomic.AtomicBoolean = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 是否已经应答过；分发器据此决定是否需要兜底应答。 */
    public val isAcked: Boolean get() = ackState.get()

    /** 应答本次互动；多次调用只会有第一次生效。 */
    public suspend fun ack(code: Int = 0) {
        if (!ackState.compareAndSet(false, true)) return
        (bot.client as? QqInteractionSupport)?.ackInteraction(interactionId, code)
    }

    /** 在当前会话里回复。 */
    public suspend fun reply(message: Message) {
        val group = groupId
        if (group != null) {
            bot.client.sendGroupMessage(group, message)
        } else {
            bot.client.sendPrivateMessage(userId ?: error("互动事件缺少用户 ID，无法回复"), message)
        }
    }

    /** 文本便捷重载。 */
    public suspend fun reply(text: String): Unit = reply(Message.text(text))
}

/**
 * 入群申请事件（`GROUP_JOIN_REQUEST`）的完整版本。
 *
 * 框架同时会把该事件发布为 `GroupRequestEvent`，让已有的自动审批插件无需改动即可工作；
 * 本类额外提供风险提示、验证问答、邀请人等官方字段。
 *
 * @property joinRequestId 审批时需要回传的申请 ID
 * @property riskTips 官方风险提示语，空字符串表示无风险提示
 * @property riskLevel `""` 无提示 / `top` 命中安全规则 / `warning` 可疑
 * @property applySource `self_apply` 主动申请 / `invited` 被邀请
 * @property invitedBy 邀请人 openid，仅 `invited` 时有值
 * @property verifyMethod 入群验证方式：`verify_message` / `admin_review_qa`
 * @property verifyMessage 验证消息内容
 * @property reviewQuestions 问答式验证的题目与答案
 */
public data class QqGroupJoinRequestEvent(
    override val bot: Bot,
    public val groupId: Long,
    public val userId: Long,
    public val groupOpenId: String,
    public val openId: String,
    public val nickname: String?,
    public val joinRequestId: String,
    public val riskTips: String = "",
    public val riskLevel: String = "",
    public val applySource: String = "",
    public val invitedBy: String = "",
    public val verifyMethod: String = "",
    public val verifyMessage: String = "",
    public val reviewQuestions: List<QqReviewQuestion> = emptyList(),
    override val timestamp: Long = System.currentTimeMillis(),
) : BotEvent

/** 入群问答式验证的一组题目与答案。 */
public data class QqReviewQuestion(
    public val question: String,
    public val answer: String,
)

/** 入群申请被平台自动审批通过（`auto_approved`）。 */
public data class QqJoinAutoApprovedEvent(
    override val bot: Bot,
    public val groupId: Long,
    public val userId: Long,
    public val nickname: String?,
    public val joinRequestId: String,
    public val strategyId: String,
    override val timestamp: Long = System.currentTimeMillis(),
) : BotEvent

/** 好友被删除（`FRIEND_DEL`）。 */
public data class QqFriendRemoveEvent(
    override val bot: Bot,
    public val userId: Long,
    public val openId: String,
    override val timestamp: Long = System.currentTimeMillis(),
) : BotEvent

/** 群消息接收开关变化（`GROUP_MSG_REJECT` / `GROUP_MSG_RECEIVE`）。 */
public data class QqGroupReceiveSwitchEvent(
    override val bot: Bot,
    public val groupId: Long,
    /** true 表示恢复接收，false 表示停止接收。 */
    public val enabled: Boolean,
    override val timestamp: Long = System.currentTimeMillis(),
) : BotEvent

/** 单聊消息接收开关变化（`C2C_MSG_REJECT` / `C2C_MSG_RECEIVE`）。 */
public data class QqC2cReceiveSwitchEvent(
    override val bot: Bot,
    public val userId: Long,
    public val openId: String,
    /** true 表示恢复接收，false 表示停止接收。 */
    public val enabled: Boolean,
    override val timestamp: Long = System.currentTimeMillis(),
) : BotEvent

/** 便捷扩展：判断 BotClient 是否具备官方 Bot 的互动应答能力。 */
public val BotClient.supportsInteractionAck: Boolean
    get() = this is QqInteractionSupport
