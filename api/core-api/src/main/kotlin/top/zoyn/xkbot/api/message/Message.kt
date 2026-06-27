package top.zoyn.xkbot.api.message

import kotlinx.serialization.Serializable

/**
 * 不可变消息对象。
 *
 * 由若干个 [MessageSegment] 组成: 
 * - [contentToString]: 人类可读文本（`@123` / `[图片]` / `[回复]`），适合关键字匹配与控制台展示。
 * - [toCQString]: OneBot CQ 码格式（`[CQ:at,qq=123]`），适合协议层互转。
 * - [toLogString]: 日志友好格式（`[At:123]` / `[Image:url]`），适合写入日志文件。
 * - [textOnly]: 仅文本段拼接，丢弃所有非文本段。
 */
@Serializable
public data class Message(
    public val segments: List<MessageSegment> = emptyList(),
) : List<MessageSegment> by segments {

    /**
     * 人类可读的消息文本表示，适合关键字匹配、命令回显、控制台展示。
     *
     * 段映射规则: 
     * - `Text` → 原文
     * - `At` → `@<qq>`；`qq <= 0` 视为 @全体 → `@全体成员`
     * - `Image` → `[图片]`
     * - `Reply` → `[回复]`
     * - `Face` → `[表情]`
     * - `Record` → `[语音]`
     * - `Forward` → `[合并转发]`
     * - `Json` → `[卡片消息]`
     * - `Video` → `[视频]`
     * - `Poke` → `[戳一戳]`
     * - `Music` → `[音乐]`
     * - `Xml` → `[XML卡片]`
     * - `Custom` → `[<type>]`
     */
    public fun contentToString(): String =
        buildString {
            for (segment in segments) {
                when (segment) {
                    is MessageSegment.Text -> append(segment.text)
                    is MessageSegment.At -> {
                        if (segment.all || segment.qq <= 0L) append("@全体成员") else append('@').append(segment.qq)
                    }
                    is MessageSegment.Image -> append("[图片]")
                    is MessageSegment.Reply -> append("[回复]")
                    is MessageSegment.Face -> append("[表情]")
                    is MessageSegment.Record -> append("[语音]")
                    is MessageSegment.Forward -> append("[合并转发]")
                    is MessageSegment.Json -> append("[卡片消息]")
                    is MessageSegment.Video -> append("[视频]")
                    is MessageSegment.Poke -> append("[戳一戳]")
                    is MessageSegment.Music -> append("[音乐]")
                    is MessageSegment.Xml -> append("[XML卡片]")
                    MessageSegment.Rps -> append("[猜拳]")
                    MessageSegment.Dice -> append("[骰子]")
                    MessageSegment.Shake -> append("[窗口抖动]")
                    is MessageSegment.Anonymous -> append("[匿名]")
                    is MessageSegment.Share -> append("[分享]")
                    is MessageSegment.Contact -> append("[推荐]")
                    is MessageSegment.Location -> append("[位置]")
                    is MessageSegment.Node -> append("[转发节点]")
                    is MessageSegment.Custom -> append('[').append(segment.type).append(']')
                }
            }
        }

    /**
     * 序列化为 OneBot CQ 码格式字符串，适合协议层互转、调试输出。
     *
     * 示例: `hello[CQ:at,qq=123][CQ:image,file=a.png]`
     */
    public fun toCQString(): String =
        buildString {
            for (segment in segments) {
                when (segment) {
                    is MessageSegment.Text -> append(segment.text)
                    is MessageSegment.At -> append("[CQ:at,qq=").append(if (segment.all) "all" else segment.qq.toString()).append(']')
                    is MessageSegment.Image -> {
                        append("[CQ:image,file=").append(segment.file)
                        segment.imageType?.let { append(",type=").append(it) }
                        segment.url?.let { append(",url=").append(it) }
                        segment.cache?.let { append(",cache=").append(if (it) 1 else 0) }
                        segment.proxy?.let { append(",proxy=").append(if (it) 1 else 0) }
                        segment.timeout?.let { append(",timeout=").append(it) }
                        append(']')
                    }
                    is MessageSegment.Reply -> append("[CQ:reply,id=").append(segment.messageId).append(']')
                    is MessageSegment.Face -> append("[CQ:face,id=").append(segment.id).append(']')
                    is MessageSegment.Record -> {
                        append("[CQ:record,file=").append(segment.file)
                        segment.magic?.let { append(",magic=").append(if (it) 1 else 0) }
                        segment.url?.let { append(",url=").append(it) }
                        segment.cache?.let { append(",cache=").append(if (it) 1 else 0) }
                        segment.proxy?.let { append(",proxy=").append(if (it) 1 else 0) }
                        segment.timeout?.let { append(",timeout=").append(it) }
                        append(']')
                    }
                    is MessageSegment.Forward -> append("[CQ:forward,id=").append(segment.id).append(']')
                    is MessageSegment.Json -> append("[CQ:json,data=").append(segment.data).append(']')
                    is MessageSegment.Video -> {
                        append("[CQ:video,file=").append(segment.file)
                        segment.url?.let { append(",url=").append(it) }
                        segment.cache?.let { append(",cache=").append(if (it) 1 else 0) }
                        segment.proxy?.let { append(",proxy=").append(if (it) 1 else 0) }
                        segment.timeout?.let { append(",timeout=").append(it) }
                        append(']')
                    }
                    is MessageSegment.Poke -> {
                        append("[CQ:poke,type=").append(segment.pokeType).append(",id=").append(segment.id)
                        segment.name?.let { append(",name=").append(it) }
                        append(']')
                    }
                    is MessageSegment.Music -> {
                        append("[CQ:music,type=").append(segment.musicType)
                        if (segment.id.isNotEmpty()) append(",id=").append(segment.id)
                        segment.url?.let { append(",url=").append(it) }
                        segment.audio?.let { append(",audio=").append(it) }
                        segment.title?.let { append(",title=").append(it) }
                        segment.content?.let { append(",content=").append(it) }
                        segment.image?.let { append(",image=").append(it) }
                        append(']')
                    }
                    is MessageSegment.Xml -> append("[CQ:xml,data=").append(segment.data).append(']')
                    MessageSegment.Rps -> append("[CQ:rps]")
                    MessageSegment.Dice -> append("[CQ:dice]")
                    MessageSegment.Shake -> append("[CQ:shake]")
                    is MessageSegment.Anonymous -> {
                        append("[CQ:anonymous")
                        segment.ignore?.let { append(",ignore=").append(if (it) 1 else 0) }
                        append(']')
                    }
                    is MessageSegment.Share -> {
                        append("[CQ:share,url=").append(segment.url).append(",title=").append(segment.title)
                        segment.content?.let { append(",content=").append(it) }
                        segment.image?.let { append(",image=").append(it) }
                        append(']')
                    }
                    is MessageSegment.Contact -> append("[CQ:contact,type=").append(segment.contactType).append(",id=").append(segment.id).append(']')
                    is MessageSegment.Location -> {
                        append("[CQ:location,lat=").append(segment.lat).append(",lon=").append(segment.lon)
                        segment.title?.let { append(",title=").append(it) }
                        segment.content?.let { append(",content=").append(it) }
                        append(']')
                    }
                    is MessageSegment.Node -> {
                        append("[CQ:node")
                        segment.id?.let { append(",id=").append(it) }
                        segment.userId?.let { append(",user_id=").append(it) }
                        segment.nickname?.let { append(",nickname=").append(it) }
                        segment.content?.let { append(",content=").append(it.toCQString()) }
                        append(']')
                    }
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

    /**
     * 转成适合写入聊天日志 / 命令回显 / 调试输出的紧凑可读字符串。
     *
     * 与 [contentToString] 的差别: 
     * - [contentToString] 输出人类可读文本（`@123` / `[图片]`），适合关键字匹配与展示。
     * - [toLogString] 输出人类可读、紧凑、不丢失关键语义的标记，适合日志。
     *
     * 段映射规则: 
     * - `Text` → 原文
     * - `At` → `[At:<qq>]`；`qq <= 0` 视为 @全体（OneBot 协议层把 `qq=all` 解码为 0）→ `[At:All]`
     * - `Image url=...` → `[Image:<url>]`
     * - `Image base64,...` → `[Image:base64,size=<原始字符串长度>]`
     * - `Image file=...` → `[Image:file=<路径>]`
     * - `Image` 其它 → `[Image:<file>]`
     * - `Reply id=...` → `[Reply:<id>]`
     * - `Face id=...` → `[Face:<id>]`
     * - `Record file=...` → `[Record:<file>]`
     * - `Forward id=...` → `[ForwardMsg]`（id 为空）/ `[ForwardMsg:<id>]`
     * - `Json data=...` → `[Json]`（仅占位，避免把整段 JSON 塞进日志）
     * - `Custom type/data` → `[<type>]` 或 `[<type>:k=v,...]`
     */
    public fun toLogString(): String =
        buildString {
            for (segment in segments) {
                when (segment) {
                    is MessageSegment.Text -> append(segment.text)
                    is MessageSegment.At -> {
                        if (segment.all || segment.qq <= 0L) append("[At:All]") else append("[At:").append(segment.qq).append(']')
                    }
                    is MessageSegment.Image -> appendImage(segment)
                    is MessageSegment.Reply -> append("[Reply:").append(segment.messageId).append(']')
                    is MessageSegment.Face -> append("[Face:").append(segment.id).append(']')
                    is MessageSegment.Record -> append("[Record:file=").append(segment.file).append(']')
                    is MessageSegment.Forward -> {
                        append("[ForwardMsg")
                        if (segment.id.isNotEmpty()) append(':').append(segment.id)
                        append(']')
                    }
                    is MessageSegment.Json -> append("[Json]")
                    is MessageSegment.Video -> {
                        append("[Video:")
                        val url = segment.url
                        if (!url.isNullOrEmpty()) append(url) else append("file=").append(segment.file)
                        append(']')
                    }
                    is MessageSegment.Poke -> append("[Poke:").append(segment.pokeType).append(',').append(segment.id).append(']')
                    is MessageSegment.Music -> append("[Music:").append(segment.musicType).append(']')
                    is MessageSegment.Xml -> append("[Xml]")
                    MessageSegment.Rps -> append("[Rps]")
                    MessageSegment.Dice -> append("[Dice]")
                    MessageSegment.Shake -> append("[Shake]")
                    is MessageSegment.Anonymous -> append("[Anonymous]")
                    is MessageSegment.Share -> append("[Share:").append(segment.title).append(']')
                    is MessageSegment.Contact -> append("[Contact:").append(segment.contactType).append(':').append(segment.id).append(']')
                    is MessageSegment.Location -> append("[Location:").append(segment.lat).append(',').append(segment.lon).append(']')
                    is MessageSegment.Node -> append("[Node]")
                    is MessageSegment.Custom -> {
                        append('[').append(segment.type)
                        if (segment.data.isNotEmpty()) {
                            append(':')
                            segment.data.entries.joinTo(this, separator = ",") { (k, v) -> "$k=$v" }
                        }
                        append(']')
                    }
                }
            }
        }

    /**
     * `Image` 段的可读化: 按 url / base64 / file 顺序识别。
     *
     * - [MessageSegment.Image.url] 优先（OneBot 协议层填好的下载 URL）
     * - 否则按 [MessageSegment.Image.file]: `http(s)://` / `base64://` / 其它当本地路径
     * - Base64 输出 size 为去掉 `base64://` 前缀后的原始字符串长度
     */
    private fun StringBuilder.appendImage(image: MessageSegment.Image) {
        val file = image.file
        val url = image.url
        when {
            !url.isNullOrEmpty() && (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) ->
                append("[Image:").append(url).append(']')
            file.startsWith("http://", ignoreCase = true) || file.startsWith("https://", ignoreCase = true) ->
                append("[Image:").append(file).append(']')
            file.startsWith("base64://", ignoreCase = true) ->
                append("[Image:base64,size=").append(file.length - "base64://".length).append(']')
            else ->
                append("[Image:file=").append(file).append(']')
        }
    }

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
    public fun atAll(): MessageBuilder = apply { segments += MessageSegment.At(0L, all = true) }
    public fun image(file: String, url: String? = null): MessageBuilder = apply { segments += MessageSegment.Image(file, url) }
    public fun reply(messageId: String): MessageBuilder = apply { segments += MessageSegment.Reply(messageId) }
    public fun face(id: Int): MessageBuilder = apply { segments += MessageSegment.Face(id) }
    public fun record(file: String): MessageBuilder = apply { segments += MessageSegment.Record(file) }
    public fun forwardId(id: String): MessageBuilder = apply { segments += MessageSegment.Forward(id) }
    public fun json(data: String): MessageBuilder = apply { segments += MessageSegment.Json(data) }
    public fun video(file: String, url: String? = null): MessageBuilder = apply { segments += MessageSegment.Video(file, url) }
    public fun poke(pokeType: Int, id: Int): MessageBuilder = apply { segments += MessageSegment.Poke(pokeType, id) }
    public fun music(musicType: String, id: String = "", url: String? = null, audio: String? = null, title: String? = null, image: String? = null): MessageBuilder =
        apply { segments += MessageSegment.Music(musicType, id, url, audio, title, image) }
    public fun xml(data: String): MessageBuilder = apply { segments += MessageSegment.Xml(data) }
    public fun segment(segment: MessageSegment): MessageBuilder = apply { segments += segment }

    public fun build(): Message = Message(segments.toList())
}

/** Kotlin DSL 入口: `message { at(123); text("...") }`。 */
public inline fun message(block: MessageBuilder.() -> Unit): Message =
    MessageBuilder().apply(block).build()
