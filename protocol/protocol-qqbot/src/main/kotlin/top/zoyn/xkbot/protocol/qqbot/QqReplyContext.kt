package top.zoyn.xkbot.protocol.qqbot

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** 官方 Bot 的会话目标类型。 */
public enum class QqTargetKind {
    GROUP,
    C2C,
}

/** 一条消息的目标（群或单聊），内部用 openid 表示。 */
public data class QqReplyTarget(
    public val appId: String,
    public val kind: QqTargetKind,
    public val openId: String,
    /** 目标在框架内的数字 ID。 */
    public val mappedId: Long,
)

/**
 * 当前事件对应的被动回复上下文。
 *
 * `event.reply()` 只能拿到目标 ID，拿不到官方要求的 `msg_id`。分发器在发布事件时把本元素放进
 * 协程上下文，客户端发送时读取它，从而让老插件的 `reply()` 自动变成合法的被动回复。
 *
 * @property msgId 入站消息 ID，用于被动回复
 * @property eventId 事件 ID，用于加群 / 好友 / 互动等事件的首次回复
 * @property receivedAt 入站时间（毫秒），用于判断被动回复窗口是否过期
 */
public class QqReplyContext(
    public val target: QqReplyTarget,
    public val msgId: String? = null,
    public val eventId: String? = null,
    public val receivedAt: Long = System.currentTimeMillis(),
) : AbstractCoroutineContextElement(QqReplyContext) {
    public companion object Key : CoroutineContext.Key<QqReplyContext>
}
