package top.zoyn.xkbot.api.command.dsl

import com.mojang.brigadier.StringReader
import com.mojang.brigadier.arguments.ArgumentType
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.QQUser
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import java.time.Duration
import java.util.concurrent.CompletableFuture

// ---------------------------------------------------------------------------
// 自定义 ArgumentType。
//
// 设计要点: 
// - 这些类型解析 token 时遇到 `\u0000<idx>\u0000` 占位符会回查 [CommandContext.getSource]
//   上的 [CommandSource.segmentRefs]，把消息段映射到对应类型（如 At -> QQUser）。
// - 没有占位符时按字面量解析（如 `@123456` 或纯数字）。
// - getExamples 仅返回字面量样例；占位符样例在用户聊天里看不到。
// ---------------------------------------------------------------------------

/**
 * 用户参数: 解析 `@<qq>` / 纯数字 / 占位符指向的 At 段为 [QQUser]。
 */
public fun user(): ArgumentType<QQUser> = UserArgumentType

/**
 * 群参数: 解析纯数字群号为 [Long]。
 */
public fun group(): ArgumentType<Long> = GroupArgumentType

/**
 * 时长参数: 解析形如 `5s` / `10m` / `2h` / `1d` 的简写为 [Duration]。
 */
public fun duration(): ArgumentType<Duration> = DurationArgumentType

/**
 * 消息余量参数: 吞掉剩余文本（含占位符，回查后还原 [MessageSegment]），返回 [Message]。
 *
 * 必须放在命令树的最末端节点；后续不能再追加 argument/literal。
 */
public fun messageRest(): ArgumentType<Message> = MessageRestArgumentType

/**
 * 图片参数: 解析占位符指向的 Image 段，返回 [MessageSegment.Image]。
 *
 * 用户发送命令时附带一张图片即可被解析。纯文本输入（如 URL）也会被包装为 Image 段。
 */
public fun image(): ArgumentType<MessageSegment.Image> = ImageArgumentType

/**
 * 回复参数: 解析占位符指向的 Reply 段，返回 [MessageSegment.Reply]。
 *
 * 用户引用一条消息并发送命令时，引用段会被解析为该参数。
 */
public fun reply(): ArgumentType<MessageSegment.Reply> = ReplyArgumentType

// ---------------------------------------------------------------------------

private object UserArgumentType : ArgumentType<QQUser> {

    private val INVALID = SimpleCommandExceptionType { "无效的用户标识，需要 @数字 / 数字 或 @某人 段" }

    override fun parse(reader: StringReader): QQUser {
        // 优先识别占位符
        if (reader.canRead() && reader.peek() == MessagePayloadEncoding.PLACEHOLDER_SENTINEL) {
            val idx = readPlaceholderIndex(reader) ?: throw INVALID.createWithContext(reader)
            // 真实回查在 getArgument 阶段拿不到 source；这里只先把 index 编进 QQUser.qq，
            // 然后在解析完成后通过 wrapper 回查。Brigadier 的 ArgumentType 没法访问 source，
            // 所以这里的策略是: 把"占位符 index"编码为负数（- (idx + 1)），后置回查。
            return QQUser(qq = -(idx.toLong() + 1L))
        }
        // 字面量路径: 可选 @ 前缀
        val hadAt = reader.canRead() && reader.peek() == '@'
        if (hadAt) reader.skip()
        val start = reader.cursor
        while (reader.canRead() && reader.peek().isDigit()) reader.skip()
        if (reader.cursor == start) throw INVALID.createWithContext(reader)
        val raw = reader.string.substring(start, reader.cursor)
        val qq = raw.toLongOrNull() ?: throw INVALID.createWithContext(reader)
        return QQUser(qq)
    }

    override fun getExamples(): Collection<String> = listOf("@123456", "123456")
}

private object GroupArgumentType : ArgumentType<Long> {

    private val INVALID = SimpleCommandExceptionType { "无效的群号，需要纯数字" }

    override fun parse(reader: StringReader): Long {
        val start = reader.cursor
        while (reader.canRead() && reader.peek().isDigit()) reader.skip()
        if (reader.cursor == start) throw INVALID.createWithContext(reader)
        return reader.string.substring(start, reader.cursor).toLongOrNull()
            ?: throw INVALID.createWithContext(reader)
    }

    override fun getExamples(): Collection<String> = listOf("123456789")
}

private object DurationArgumentType : ArgumentType<Duration> {

    private val INVALID = SimpleCommandExceptionType { "无效的时长，需要形如 5s / 10m / 2h / 1d" }

    override fun parse(reader: StringReader): Duration {
        val start = reader.cursor
        while (reader.canRead() && reader.peek().isDigit()) reader.skip()
        if (reader.cursor == start) throw INVALID.createWithContext(reader)
        val numeric = reader.string.substring(start, reader.cursor).toLongOrNull()
            ?: throw INVALID.createWithContext(reader)
        if (!reader.canRead()) throw INVALID.createWithContext(reader)
        val unit = reader.read()
        return when (unit) {
            's' -> Duration.ofSeconds(numeric)
            'm' -> Duration.ofMinutes(numeric)
            'h' -> Duration.ofHours(numeric)
            'd' -> Duration.ofDays(numeric)
            else -> throw INVALID.createWithContext(reader)
        }
    }

    override fun getExamples(): Collection<String> = listOf("5s", "10m", "2h", "1d")
}

/**
 * 消息余量参数。把 reader 当前位置到末尾的所有内容（含占位符）作为余量；解析阶段只把字符串
 * 切回 [Message] 段表示。占位符在执行时由 [resolveMessageArgument] 真正回查。
 */
private object MessageRestArgumentType : ArgumentType<Message> {

    override fun parse(reader: StringReader): Message {
        val rest = reader.remaining
        reader.cursor = reader.totalLength
        return Message(listOf(MessageSegment.Text(rest)))
    }

    override fun getExamples(): Collection<String> = listOf("hello", "你好 [@某人]")
}

private object ImageArgumentType : ArgumentType<MessageSegment.Image> {

    private val INVALID = SimpleCommandExceptionType { "需要一张图片" }

    override fun parse(reader: StringReader): MessageSegment.Image {
        // 占位符路径: 消息中的图片段
        if (reader.canRead() && reader.peek() == MessagePayloadEncoding.PLACEHOLDER_SENTINEL) {
            val idx = readPlaceholderIndex(reader) ?: throw INVALID.createWithContext(reader)
            // 编码为负数索引，后续通过 imageArg() 回查
            return MessageSegment.Image(file = "\u0000placeholder:$idx")
        }
        // 字面量路径: URL 或文件路径
        val start = reader.cursor
        while (reader.canRead() && reader.peek() != ' ') reader.skip()
        if (reader.cursor == start) throw INVALID.createWithContext(reader)
        val file = reader.string.substring(start, reader.cursor)
        return MessageSegment.Image(file = file)
    }

    override fun getExamples(): Collection<String> = listOf("[图片]", "https://example.com/img.png")
}

private object ReplyArgumentType : ArgumentType<MessageSegment.Reply> {

    private val INVALID = SimpleCommandExceptionType { "需要引用一条消息" }

    override fun parse(reader: StringReader): MessageSegment.Reply {
        // 占位符路径: 消息中的引用段
        if (reader.canRead() && reader.peek() == MessagePayloadEncoding.PLACEHOLDER_SENTINEL) {
            val idx = readPlaceholderIndex(reader) ?: throw INVALID.createWithContext(reader)
            return MessageSegment.Reply(messageId = "\u0000placeholder:$idx")
        }
        // 字面量路径: 直接输入 messageId
        val start = reader.cursor
        while (reader.canRead() && reader.peek() != ' ') reader.skip()
        if (reader.cursor == start) throw INVALID.createWithContext(reader)
        val messageId = reader.string.substring(start, reader.cursor)
        return MessageSegment.Reply(messageId = messageId)
    }

    override fun getExamples(): Collection<String> = listOf("[回复]")
}

// ---------------------------------------------------------------------------
// Resolver: 在 executes {} 中调用，把"占位符还没解析"的中间结果回查为最终值。
// ---------------------------------------------------------------------------

/**
 * 在 executes {} 体内拿到真正的 [QQUser]: 如果原始解析得到的 qq 是负数（编码了占位符 index），
 * 就回查 [CommandSource.segmentRefs] 找到对应的 [MessageSegment.At] 段。
 */
public fun CommandContext<CommandSource>.userArg(name: String): QQUser {
    val raw = getArgument(name, QQUser::class.java)
    if (raw.qq >= 0) return raw
    val idx = (-raw.qq - 1L).toInt()
    val seg = source.segmentRefs.getOrNull(idx) as? MessageSegment.At
        ?: throw IllegalArgumentException("参数 $name 占位符 [$idx] 不指向 At 段")
    return QQUser(qq = seg.qq)
}

/**
 * 把 [messageRest] 解析得到的中间 [Message] 中的占位符替换为 [CommandSource.segmentRefs] 里的真实段。
 */
public fun CommandContext<CommandSource>.messageArg(name: String): Message {
    val raw = getArgument(name, Message::class.java)
    val rest = (raw.segments.singleOrNull() as? MessageSegment.Text)?.text ?: return raw
    return decodePlaceholders(rest, source.segmentRefs)
}

/**
 * 在 executes {} 体内拿到真正的 [MessageSegment.Image]: 如果是占位符编码，回查 segmentRefs。
 */
public fun CommandContext<CommandSource>.imageArg(name: String): MessageSegment.Image {
    val raw = getArgument(name, MessageSegment.Image::class.java)
    if (!raw.file.startsWith("\u0000placeholder:")) return raw
    val idx = raw.file.removePrefix("\u0000placeholder:").toIntOrNull()
        ?: throw IllegalArgumentException("参数 $name 占位符格式错误")
    val seg = source.segmentRefs.getOrNull(idx) as? MessageSegment.Image
        ?: throw IllegalArgumentException("参数 $name 占位符 [$idx] 不指向 Image 段")
    return seg
}

/**
 * 在 executes {} 体内拿到真正的 [MessageSegment.Reply]: 如果是占位符编码，回查 segmentRefs。
 */
public fun CommandContext<CommandSource>.replyArg(name: String): MessageSegment.Reply {
    val raw = getArgument(name, MessageSegment.Reply::class.java)
    if (!raw.messageId.startsWith("\u0000placeholder:")) return raw
    val idx = raw.messageId.removePrefix("\u0000placeholder:").toIntOrNull()
        ?: throw IllegalArgumentException("参数 $name 占位符格式错误")
    val seg = source.segmentRefs.getOrNull(idx) as? MessageSegment.Reply
        ?: throw IllegalArgumentException("参数 $name 占位符 [$idx] 不指向 Reply 段")
    return seg
}

private fun decodePlaceholders(text: String, refs: List<MessageSegment>): Message {
    val builder = mutableListOf<MessageSegment>()
    val pattern = MessagePayloadEncoding.PLACEHOLDER_PATTERN
    var cursor = 0
    for (match in pattern.findAll(text)) {
        val before = text.substring(cursor, match.range.first)
        if (before.isNotEmpty()) builder += MessageSegment.Text(before)
        val idx = match.groupValues[1].toIntOrNull()
        val seg = idx?.let { refs.getOrNull(it) }
        if (seg != null) builder += seg
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        val tail = text.substring(cursor)
        if (tail.isNotEmpty()) builder += MessageSegment.Text(tail)
    }
    return Message(builder)
}

private fun readPlaceholderIndex(reader: StringReader): Int? {
    val mark = reader.cursor
    if (!reader.canRead() || reader.peek() != MessagePayloadEncoding.PLACEHOLDER_SENTINEL) {
        return null
    }
    reader.skip()
    val start = reader.cursor
    while (reader.canRead() && reader.peek().isDigit()) reader.skip()
    if (reader.cursor == start) {
        reader.cursor = mark
        return null
    }
    val numStr = reader.string.substring(start, reader.cursor)
    if (!reader.canRead() || reader.peek() != MessagePayloadEncoding.PLACEHOLDER_SENTINEL) {
        reader.cursor = mark
        return null
    }
    reader.skip()
    return numStr.toIntOrNull()
}

/** 给 ArgumentType 提供一个空 suggestions（DSL 层 suggests {} 才是主路径）。 */
@Suppress("unused")
internal fun emptySuggestions(builder: SuggestionsBuilder): CompletableFuture<Suggestions> =
    builder.buildFuture()
