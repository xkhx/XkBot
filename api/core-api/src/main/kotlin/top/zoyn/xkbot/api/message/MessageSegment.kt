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

    @Serializable
    public data class Video(
        public val file: String,
        public val url: String? = null,
    ) : MessageSegment {
        override val type: String get() = "video"
    }

    /** 戳一戳（窗口抖动）。`pokeType` 和 `id` 对应 OneBot v11 的 type/id 字段。 */
    @Serializable
    public data class Poke(
        public val pokeType: Int,
        public val id: Int,
    ) : MessageSegment {
        override val type: String get() = "poke"
    }

    /**
     * 音乐分享。
     *
     * - `musicType` = `"qq"` / `"163"` / `"custom"`
     * - 非 custom 时只需 `id`（平台歌曲 ID）
     * - custom 时需要 `url`（跳转链接）、`audio`（音频链接）、`title`、`image`
     */
    @Serializable
    public data class Music(
        public val musicType: String,
        public val id: String = "",
        public val url: String? = null,
        public val audio: String? = null,
        public val title: String? = null,
        public val image: String? = null,
    ) : MessageSegment {
        override val type: String get() = "music"
    }

    @Serializable
    public data class Xml(public val data: String) : MessageSegment {
        override val type: String get() = "xml"
    }

    /** 自定义 / 未识别的段，原样保留。 */
    @Serializable
    public data class Custom(
        override val type: String,
        public val data: Map<String, String> = emptyMap(),
    ) : MessageSegment
}
