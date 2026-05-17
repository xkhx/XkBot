package top.zoyn.xkbot.api.event

import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.message.Message

/** 框架内所有事件的根接口。 */
public interface Event {
    public val timestamp: Long
}

/** 与某个 Bot 关联的事件。 */
public interface BotEvent : Event {
    public val bot: Bot
}

/**
 * 消息事件基础接口。第一版仅区分群消息 / 私聊消息。
 */
public sealed interface MessageEvent : BotEvent {
    public val senderId: Long
    public val senderNickname: String?
    public val message: Message
    public val messageId: String

    public val client: BotClient get() = bot.client

    public suspend fun reply(message: Message)

    public suspend fun reply(text: String): Unit = reply(Message.text(text))
}

/** 群消息。 */
public data class GroupMessageEvent(
    override val bot: Bot,
    public val groupId: Long,
    override val senderId: Long,
    override val senderNickname: String?,
    override val message: Message,
    override val messageId: String,
    override val timestamp: Long = System.currentTimeMillis(),
) : MessageEvent {
    override suspend fun reply(message: Message) {
        bot.client.sendGroupMessage(groupId, message)
    }
}

/** 私聊消息。 */
public data class PrivateMessageEvent(
    override val bot: Bot,
    override val senderId: Long,
    override val senderNickname: String?,
    override val message: Message,
    override val messageId: String,
    override val timestamp: Long = System.currentTimeMillis(),
) : MessageEvent {
    override suspend fun reply(message: Message) {
        bot.client.sendPrivateMessage(senderId, message)
    }
}

/** 通知 / 请求 / 元事件。本轮仅作为 sealed 占位。 */
public sealed interface NoticeEvent : BotEvent
public sealed interface RequestEvent : BotEvent
public sealed interface MetaEvent : BotEvent

/** 插件抛出未处理异常时框架发布的事件。 */
public data class PluginErrorEvent(
    public val pluginId: String,
    public val cause: Throwable,
    override val timestamp: Long = System.currentTimeMillis(),
) : Event
