package top.zoyn.xkbot.api.bot

import top.zoyn.xkbot.api.message.Message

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
 */
public interface BotClient {
    public suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt
    public suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt

    /** 便捷文本重载。 */
    public suspend fun sendPrivateMessage(userId: Long, message: String): MessageReceipt =
        sendPrivateMessage(userId, Message.text(message))

    public suspend fun sendGroupMessage(groupId: Long, message: String): MessageReceipt =
        sendGroupMessage(groupId, Message.text(message))
}

/**
 * 消息发送回执；底层实现可能暂时无法提供 messageId。
 */
public data class MessageReceipt(
    public val messageId: String? = null,
)
