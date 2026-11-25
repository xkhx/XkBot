package top.zoyn.xkbot.api.history

/**
 * 会话类型。首版只有群聊；不要用未实现的枚举值暗示已支持私聊或频道。
 */
public enum class ConversationType {
    GROUP,
}

/**
 * 会话键。
 *
 * 官方 Bot 的数字 ID 是按机器人映射的，因此作用域必须同时带 [platform] 与 [botId]，
 * 否则不同协议、不同机器人下相同的数字 ID 会串数据。
 *
 * @property platform `onebot11` / `qq-official`，与 `Bot.platform` 一致
 * @property botId 机器人 ID（OneBot 为 QQ 号，官方 Bot 为 AppID）
 * @property type 会话类型，首版仅 [ConversationType.GROUP]
 * @property conversationId 会话 ID 的字符串形式（群号或官方 Bot 的映射群 ID）
 */
public data class ConversationKey(
    public val platform: String,
    public val botId: Long,
    public val type: ConversationType,
    public val conversationId: String,
)

/**
 * 单条消息的键。
 *
 * @property messageId 平台消息 ID，原样保留为字符串（不转数字）
 */
public data class MessageKey(
    public val scope: ConversationKey,
    public val messageId: String,
)

/** 消息方向。 */
public enum class MessageDirection {
    /** 别人发到群里的消息。 */
    INBOUND,

    /** 通过框架成功发出的消息。 */
    OUTBOUND,
}

/**
 * 时间的来源。
 *
 * 只有平台明确提供发送时间时才允许 [PLATFORM]；否则用本地接收时间并标 [LOCAL_RECEIVE]，
 * 不能把本地时间伪装成平台发送时间。
 */
public enum class TimeSource {
    /** 平台事件里给出的发送时间。 */
    PLATFORM,

    /** 框架本地接收或确认时间。 */
    LOCAL_RECEIVE,
}
