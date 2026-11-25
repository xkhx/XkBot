package top.zoyn.xkbot.api.message

import kotlinx.serialization.SerialName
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
    public data class At(
        /** 被 @ 的 QQ；[all] 为 true 时该值仅作兼容占位。 */
        public val qq: Long,
        public val all: Boolean = false,
    ) : MessageSegment {
        override val type: String get() = "at"
    }

    @Serializable
    public data class Image(
        public val file: String,
        public val url: String? = null,
        /** OneBot `type` 字段，例如 flash；null 表示普通图片。 */
        public val imageType: String? = null,
        public val cache: Boolean? = null,
        public val proxy: Boolean? = null,
        public val timeout: Int? = null,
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
    public data class Record(
        public val file: String,
        public val magic: Boolean? = null,
        public val url: String? = null,
        public val cache: Boolean? = null,
        public val proxy: Boolean? = null,
        public val timeout: Int? = null,
    ) : MessageSegment {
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
        public val cache: Boolean? = null,
        public val proxy: Boolean? = null,
        public val timeout: Int? = null,
    ) : MessageSegment {
        override val type: String get() = "video"
    }

    /** 戳一戳（窗口抖动）。`pokeType` 和 `id` 对应 OneBot v11 的 type/id 字段。 */
    @Serializable
    public data class Poke(
        public val pokeType: Int,
        public val id: Int,
        public val name: String? = null,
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
        public val content: String? = null,
    ) : MessageSegment {
        override val type: String get() = "music"
    }

    @Serializable
    public data class Xml(public val data: String) : MessageSegment {
        override val type: String get() = "xml"
    }

    /** 猜拳魔法表情。 */
    @Serializable
    public data object Rps : MessageSegment {
        override val type: String get() = "rps"
    }

    /** 掷骰子魔法表情。 */
    @Serializable
    public data object Dice : MessageSegment {
        override val type: String get() = "dice"
    }

    /** 窗口抖动。 */
    @Serializable
    public data object Shake : MessageSegment {
        override val type: String get() = "shake"
    }

    /** 匿名发消息段。 */
    @Serializable
    public data class Anonymous(
        public val ignore: Boolean? = null,
    ) : MessageSegment {
        override val type: String get() = "anonymous"
    }

    /** 链接分享。 */
    @Serializable
    public data class Share(
        public val url: String,
        public val title: String,
        public val content: String? = null,
        public val image: String? = null,
    ) : MessageSegment {
        override val type: String get() = "share"
    }

    /** 推荐好友 / 推荐群。 */
    @Serializable
    public data class Contact(
        public val contactType: String,
        public val id: String,
    ) : MessageSegment {
        override val type: String get() = "contact"
    }

    /** 位置分享。 */
    @Serializable
    public data class Location(
        public val lat: String,
        public val lon: String,
        public val title: String? = null,
        public val content: String? = null,
    ) : MessageSegment {
        override val type: String get() = "location"
    }

    /** 合并转发节点；[id] 非空时表示引用已有消息，否则使用自定义节点字段。 */
    @Serializable
    public data class Node(
        public val id: String? = null,
        public val userId: Long? = null,
        public val nickname: String? = null,
        public val content: Message? = null,
    ) : MessageSegment {
        override val type: String get() = "node"
    }

    /** 自定义 / 未识别的段，原样保留。 */
    @Serializable
    public data class Custom(
        // `type` 是多态序列化的类型判别键（classDiscriminator），这个字段若仍叫 `type`
        // 会让 kotlinx.serialization 直接抛 "conflicts with JSON class discriminator"；
        // 因此换一个序列化名，Kotlin 侧仍是 `segment.type`，源码与二进制都不受影响。
        @SerialName("custom_type") override val type: String,
        public val data: Map<String, String> = emptyMap(),
    ) : MessageSegment
}
