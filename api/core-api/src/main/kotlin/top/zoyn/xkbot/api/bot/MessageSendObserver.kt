package top.zoyn.xkbot.api.bot

import top.zoyn.xkbot.api.message.Message

/** 发送结果的三态。 */
public enum class SendResultStatus {
    /** 上游明确确认成功。 */
    CONFIRMED,

    /** 明确失败，只用于诊断，不作为聊天历史。 */
    FAILED,

    /** 超时、连接中断等无法确认结果；不假装成功或失败。 */
    UNKNOWN,
}

/**
 * 一条实际发出的消息。
 *
 * 官方 Bot 会把一条框架消息拆成多个物理分片，[chunkIndex] / [chunkTotal] 用于区分；
 * [correlationId] 是本次发送操作的关联标识（OneBot 的 `echo`、官方 Bot 的请求序号），
 * **不是**聊天消息的幂等键。
 */
public data class SentMessage(
    public val platform: String,
    public val botId: Long,
    /** `group` / `private`。 */
    public val conversationType: String,
    public val conversationId: String,
    public val message: Message,
    /** 平台消息 ID；未确认或协议未返回时为 null。 */
    public val messageId: String?,
    public val correlationId: String? = null,
    public val chunkIndex: Int = 0,
    public val chunkTotal: Int = 1,
    /** 确认时间（epoch 毫秒）。 */
    public val confirmedAt: Long,
    public val status: SendResultStatus,
    /** 便于沿用旧计数的动作名，如 `send_group_msg`。 */
    public val action: String = "",
)

/**
 * 发送结果观察者（框架内部通道）。
 *
 * 用于聊天历史等**框架自带**能力采集出站消息；不注册为公共服务，普通插件不能伪造记录。
 * 实现必须快速返回（入队即可），不得在发送协程里做长事务。
 */
public fun interface MessageSendObserver {
    public suspend fun onSent(event: SentMessage)
}

/**
 * 安全地通知观察者。
 *
 * - 观察者异常不得改变原发送调用的结果，也不得诱发重复发送
 * - 遵守协程取消语义：`CancellationException` 必须继续抛出，不被吞掉
 */
public suspend fun notifySendObserver(observer: MessageSendObserver?, event: SentMessage) {
    if (observer == null) return
    try {
        observer.onSent(event)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Throwable) {
        // 观察器故障仅忽略：历史记录失败不能影响业务发送
    }
}
