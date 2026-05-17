package top.zoyn.xkbot.api.message

import kotlinx.serialization.Serializable

/**
 * 不可变消息对象。
 *
 * 由若干个 [MessageSegment] 组成；通过 [contentToString] 可得到 CQ 码风格的可读字符串。
 */
@Serializable
public data class Message(
    public val segments: List<MessageSegment> = emptyList(),
) : List<MessageSegment> by segments {

    /**
     * 仅文本段拼接结果，便于关键字匹配；非文本段会被替换为 CQ 码占位串。
     */
    public fun contentToString(): String =
        buildString {
            for (segment in segments) {
                when (segment) {
                    is MessageSegment.Text -> append(segment.text)
                    is MessageSegment.At -> append("[CQ:at,qq=").append(segment.qq).append(']')
                    is MessageSegment.Image -> append("[CQ:image,file=").append(segment.file).append(']')
                    is MessageSegment.Reply -> append("[CQ:reply,id=").append(segment.messageId).append(']')
                    is MessageSegment.Face -> append("[CQ:face,id=").append(segment.id).append(']')
                    is MessageSegment.Record -> append("[CQ:record,file=").append(segment.file).append(']')
                    is MessageSegment.Forward -> append("[CQ:forward,id=").append(segment.id).append(']')
                    is MessageSegment.Json -> append("[CQ:json,data=").append(segment.data).append(']')
                    is MessageSegment.Custom -> {
                        append("[CQ:").append(segment.type)
                        for ((k, v) in segment.data) append(',').append(k).append('=').append(v)
                        append(']')
                    }
                }
            }
        }

    /** 仅文本段拼接，不带任何 CQ 码占位。 */
    public fun textOnly(): String =
        segments.filterIsInstance<MessageSegment.Text>().joinToString(separator = "") { it.text }

    public companion object {
        public val EMPTY: Message = Message(emptyList())

        public fun text(text: String): Message = Message(listOf(MessageSegment.Text(text)))
    }
}

/**
 * [Message] 构建器。
 */
public class MessageBuilder @PublishedApi internal constructor() {
    private val segments: MutableList<MessageSegment> = mutableListOf()

    public fun text(value: String): MessageBuilder = apply { segments += MessageSegment.Text(value) }
    public fun at(qq: Long): MessageBuilder = apply { segments += MessageSegment.At(qq) }
    public fun image(file: String, url: String? = null): MessageBuilder = apply { segments += MessageSegment.Image(file, url) }
    public fun reply(messageId: String): MessageBuilder = apply { segments += MessageSegment.Reply(messageId) }
    public fun face(id: Int): MessageBuilder = apply { segments += MessageSegment.Face(id) }
    public fun record(file: String): MessageBuilder = apply { segments += MessageSegment.Record(file) }
    public fun forwardId(id: String): MessageBuilder = apply { segments += MessageSegment.Forward(id) }
    public fun json(data: String): MessageBuilder = apply { segments += MessageSegment.Json(data) }
    public fun segment(segment: MessageSegment): MessageBuilder = apply { segments += segment }

    public fun build(): Message = Message(segments.toList())
}

/** Kotlin DSL 入口：`message { at(123); text("...") }`。 */
public inline fun message(block: MessageBuilder.() -> Unit): Message =
    MessageBuilder().apply(block).build()
