package top.zoyn.xkbot.api.message

import kotlinx.serialization.Serializable
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageDetail

/**
 * OneBot v11 消息段。
 *
 * 框架内部以不可变的 [MessageSegment] 列表（[Message]）表示一条消息。
 * 协议层负责把它和 OneBot 的 array / CQ 码字符串形式互转。
 */
@Serializable
public sealed interface MessageSegment {

    /** OneBot 段类型，例如 `text` / `at`。 */
    public val type: String

    @Serializable
    public data class Text(public val text: String) : MessageSegment {
        override val type: String get() = "text"
    }

    @Serializable
    public data class At(public val qq: Long) : MessageSegment {
        override val type: String get() = "at"
    }

    @Serializable
    public data class Image(
        public val file: String,
        public val url: String? = null,
    ) : MessageSegment {
        override val type: String get() = "image"
    }

    @Serializable
    public data class Reply(public val messageId: String) : MessageSegment {
        override val type: String get() = "reply"

        /** 查询被引用消息的详情（内容、发送者等）。查询失败返回 null。 */
        public suspend fun getMessage(bot: BotClient): MessageDetail? =
            bot.getMessage(messageId)
    }

    @Serializable
    public data class Face(public val id: Int) : MessageSegment {
        override val type: String get() = "face"
    }

    @Serializable
    public data class Record(public val file: String) : MessageSegment {
        override val type: String get() = "record"
    }

    @Serializable
    public data class Forward(public val id: String) : MessageSegment {
        override val type: String get() = "forward"
    }

    @Serializable
    public data class Json(public val data: String) : MessageSegment {
        override val type: String get() = "json"
    }

    /** 自定义 / 未识别的段，原样保留。 */
    @Serializable
    public data class Custom(
        override val type: String,
        public val data: Map<String, String> = emptyMap(),
    ) : MessageSegment
}
