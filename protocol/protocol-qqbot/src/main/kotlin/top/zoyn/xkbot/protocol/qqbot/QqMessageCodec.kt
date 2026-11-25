package top.zoyn.xkbot.protocol.qqbot

import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.qqbot.QqSegments

/** 出站消息的媒体来源。 */
public sealed interface QqMediaSource {
    /** 官方可直接下载的 http(s) 地址。 */
    public data class Url(public val url: String) : QqMediaSource

    /** 内联数据，`base64://` 之后的原始 base64 内容。 */
    public data class Base64(public val data: String) : QqMediaSource

    /** 本地文件路径。 */
    public data class LocalFile(public val path: String) : QqMediaSource
}

/** 出站媒体描述。`fileType` 对应官方 `file_type`：1 图片、2 视频、3 语音、4 文件。 */
public data class QqMedia(
    public val fileType: Int,
    public val source: QqMediaSource,
    public val filename: String? = null,
)

/**
 * 一条待发送的官方 Bot 消息。
 *
 * 官方限制：一条消息最多携带一个媒体，因此 [QqMessageCodec.encode] 会把含多个媒体的
 * 框架消息拆成多条 [QqOutgoing]，由客户端逐条发送并递增 `msg_seq`。
 */
public data class QqOutgoing(
    public val text: String = "",
    public val media: QqMedia? = null,
    public val markdown: String? = null,
    public val keyboard: String? = null,
    public val replyTo: String? = null,
) {
    /** 官方 `msg_type`：0 文本、2 Markdown、7 富媒体。 */
    public val msgType: Int
        get() = when {
            markdown != null -> 2
            media != null -> 7
            else -> 0
        }

    /** 该条消息是否为空（无文本、无媒体、无 Markdown）。 */
    public val isEmpty: Boolean
        get() = text.isEmpty() && media == null && markdown == null
}

/**
 * 官方 Bot 消息编解码。
 *
 * 入站：把 `content` 里的 `<@openid>` / `<@all>` 占位符、`mentions[]`、`attachments[]`
 * 转成框架的 [MessageSegment]。出站：把框架消息转成若干 [QqOutgoing]。
 */
public object QqMessageCodec {

    /** `content` 里 @ 某人 / @全体 的占位符。 */
    private val MENTION_PATTERN: Regex = Regex("<@(all|[0-9A-Za-z_-]+)>")

    /**
     * 入站：解析 `content`。
     *
     * @param content 官方正文（@ 成员已被替换为 `<@openid>`，@全体为 `<@all>`）
     * @param resolveOpenId openid → 数字 ID，首次见到时会分配
     */
    public suspend fun decodeContent(
        content: String,
        resolveOpenId: suspend (String) -> Long,
    ): List<MessageSegment> {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return emptyList()
        val segments = mutableListOf<MessageSegment>()
        var last = 0
        for (match in MENTION_PATTERN.findAll(trimmed)) {
            if (match.range.first > last) {
                segments += MessageSegment.Text(trimmed.substring(last, match.range.first))
            }
            val target = match.groupValues[1]
            if (target == "all") {
                segments += MessageSegment.At(0L, all = true)
            } else {
                segments += MessageSegment.At(resolveOpenId(target))
            }
            last = match.range.last + 1
        }
        if (last < trimmed.length) {
            segments += MessageSegment.Text(trimmed.substring(last))
        }
        return segments
    }

    /**
     * 入站：把附件转成消息段。
     *
     * `content_type` 形如 `image/jpeg`、`voice`、`video/mp4`、`file`。
     */
    public fun decodeAttachments(attachments: List<QqAttachment>): List<MessageSegment> =
        attachments.map { attachment ->
            when {
                attachment.contentType.startsWith("image/") -> MessageSegment.Image(
                    file = attachment.url,
                    url = attachment.url,
                )
                attachment.contentType == "voice" -> MessageSegment.Record(
                    file = attachment.wavUrl ?: attachment.url,
                )
                attachment.contentType.startsWith("video/") -> MessageSegment.Video(
                    file = attachment.url,
                    url = attachment.url,
                )
                else -> MessageSegment.Custom(
                    "file",
                    buildMap {
                        put("url", attachment.url)
                        put("filename", attachment.filename)
                        put("size", attachment.size.toString())
                    },
                )
            }
        }

    /**
     * 出站：把框架消息拆成若干官方消息。
     *
     * 规则：
     * - 连续的文本段拼成一条 `msg_type = 0`
     * - 每个媒体单独占一条 `msg_type = 7`（官方限制一条消息一个媒体），媒体前的文本随该条发送
     * - `Reply` 段转成 `message_reference`，只挂在第一条
     * - `qq_markdown` 段整条转成 `msg_type = 2`，`qq_keyboard` 附加到最近一条
     * - 官方不支持的段（表情、戳一戳等）按 [degradeUnsupported] 决定丢弃还是转成文本占位
     */
    public fun encode(message: Message, degradeUnsupported: Boolean = true): List<QqOutgoing> {
        val chunks = mutableListOf<QqOutgoing>()
        val text = StringBuilder()
        var replyTo: String? = null
        var keyboard: String? = null
        var markdown: String? = null

        fun flushTextOnly() {
            val current = text.toString()
            if (current.isEmpty() && markdown == null && keyboard == null && replyTo == null) return
            chunks += QqOutgoing(
                text = current,
                markdown = markdown,
                keyboard = keyboard,
                replyTo = replyTo,
            )
            text.setLength(0)
            markdown = null
            keyboard = null
            replyTo = null
        }

        fun flushMedia(media: QqMedia?) {
            // Markdown 独占一条，先把它发出去，避免和富媒体挤在同一条
            if (markdown != null) {
                chunks += QqOutgoing(markdown = markdown, keyboard = keyboard, replyTo = replyTo)
                markdown = null
                keyboard = null
                replyTo = null
            }
            val current = text.toString()
            text.setLength(0)
            if (current.isEmpty() && media == null) return
            chunks += QqOutgoing(
                text = current,
                media = media,
                keyboard = keyboard,
                replyTo = replyTo,
            )
            // 引用与按钮只挂在第一条
            replyTo = null
            keyboard = null
        }

        for (segment in message.segments) {
            when (segment) {
                is MessageSegment.Text -> text.append(segment.text)
                is MessageSegment.At -> {
                    if (segment.all) {
                        text.append("@全体成员 ")
                    } else {
                        // 官方出站 @ 单个用户的语法文档未明确，先降级为文本（见计划 §10 风险 1）
                        text.append('@').append(segment.qq).append(' ')
                    }
                }
                is MessageSegment.Image -> {
                    flushMedia(resolveMedia(segment.file, segment.url, fileType = 1))
                }
                is MessageSegment.Video -> {
                    flushMedia(resolveMedia(segment.file, segment.url, fileType = 2))
                }
                is MessageSegment.Record -> {
                    flushMedia(resolveMedia(segment.file, segment.url, fileType = 3))
                }
                is MessageSegment.Reply -> if (replyTo == null) replyTo = segment.messageId
                is MessageSegment.Custom -> when (segment.type) {
                    QqSegments.TYPE_MARKDOWN -> {
                        // Markdown 独占一条：先把已累积的文本吐出去，再挂在自己的分段上
                        if (text.isNotEmpty()) flushTextOnly()
                        markdown = segment.data["content"].orEmpty()
                    }
                    QqSegments.TYPE_KEYBOARD -> keyboard = segment.data["json"]
                    QqSegments.TYPE_FILE -> {
                        val url = segment.data["url"].orEmpty()
                        flushMedia(
                            QqMedia(
                                fileType = 4,
                                source = mediaSource(url),
                                filename = segment.data["filename"],
                            ),
                        )
                    }
                    else -> if (degradeUnsupported) {
                        text.append('[').append(segment.type).append(']')
                    }
                }
                else -> if (degradeUnsupported) {
                    text.append(placeholderOf(segment))
                }
            }
        }
        flushTextOnly()

        // 只有 keyboard 没有正文时，也要发一条文本承载按钮
        if (chunks.isEmpty() && (keyboard != null || replyTo != null)) {
            chunks += QqOutgoing(keyboard = keyboard, replyTo = replyTo)
        }
        return chunks
    }

    private fun resolveMedia(file: String, url: String?, fileType: Int): QqMedia {
        val source = mediaSource(url?.takeIf { it.isNotEmpty() } ?: file)
        return QqMedia(fileType = fileType, source = source)
    }

    private fun mediaSource(raw: String): QqMediaSource = when {
        raw.startsWith("base64://", ignoreCase = true) -> QqMediaSource.Base64(raw.removePrefix("base64://"))
        raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true) ->
            QqMediaSource.Url(raw)
        raw.startsWith("file://", ignoreCase = true) -> QqMediaSource.LocalFile(raw.removePrefix("file://"))
        else -> QqMediaSource.LocalFile(raw)
    }

    private fun placeholderOf(segment: MessageSegment): String = when (segment) {
        is MessageSegment.Face -> "[表情]"
        MessageSegment.Rps -> "[猜拳]"
        MessageSegment.Dice -> "[骰子]"
        MessageSegment.Shake -> "[窗口抖动]"
        is MessageSegment.Json -> "[卡片消息]"
        is MessageSegment.Xml -> "[XML卡片]"
        is MessageSegment.Music -> "[音乐]"
        is MessageSegment.Poke -> "[戳一戳]"
        is MessageSegment.Share -> "[分享:${segment.title}]"
        is MessageSegment.Contact -> "[推荐]"
        is MessageSegment.Location -> "[位置]"
        is MessageSegment.Forward -> "[合并转发]"
        is MessageSegment.Node -> "[转发节点]"
        is MessageSegment.Anonymous -> "[匿名]"
        else -> "[${segment.type}]"
    }

    /**
     * 合并转发降级：官方没有转发能力，转成一条 Markdown。
     *
     * 需要调用方提供节点里的昵称与正文。
     */
    public fun encodeForwardAsMarkdown(nodes: List<Pair<String, String>>): QqOutgoing {
        val content = nodes.joinToString("\n\n") { (nickname, text) -> "**$nickname**：$text" }
        return QqOutgoing(markdown = content)
    }
}

/** 官方消息附件（入站）。 */
public data class QqAttachment(
    public val url: String,
    /** `image/jpeg`、`voice`、`video/mp4`、`file` 等。 */
    public val contentType: String = "",
    public val filename: String = "",
    public val size: Long = 0L,
    public val width: Int = 0,
    public val height: Int = 0,
    /** 语音消息专用：SILK 转换后的 WAV 地址。 */
    public val wavUrl: String? = null,
    /** 语音消息专用：ASR 识别文本。 */
    public val asrText: String? = null,
)
