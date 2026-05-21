package top.zoyn.xkbot.api.command.dsl

import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment

/**
 * 消息段 ↔ 命令字符串编码。
 *
 * 处理消息段冲突的方式（对应 PLAN 6.2 节末尾）: 
 * - 文本段直接拼接进 payload
 * - 非文本段（At、Image、Reply 等）替换成 `\u0000<index>\u0000` 占位符串，原始段挂到
 *   `CommandSource.segmentRefs` 上；自定义 ArgumentType 通过 [PLACEHOLDER_PATTERN]
 *   识别占位符并按索引回查段
 *
 * 选用 NUL 字符做哨兵是因为它在正常文本里几乎不会出现，且 Brigadier 默认 tokenizer 不会切分它。
 *
 * 协议无关: 放在 API 层，便于将来其它协议层（Satori 等）共享同一套编码。
 */
public object MessagePayloadEncoding {

    /** 占位符哨兵字符（NUL）。 */
    public const val PLACEHOLDER_SENTINEL: Char = '\u0000'

    /** 占位符正则: `\u0000<digits>\u0000`。 */
    public val PLACEHOLDER_PATTERN: Regex = Regex("\u0000(\\d+)\u0000")

    /**
     * 把 [Message] 编码为「带占位符的字符串 + 非文本段索引表」。
     *
     * 文本段直接拼接；非文本段用 `\u0000<index>\u0000` 替代。同一个非文本段在多次 encode
     * 时不复用 index，每次都重新编号。
     */
    public fun encodeWithPlaceholders(message: Message): Pair<String, List<MessageSegment>> {
        val refs = mutableListOf<MessageSegment>()
        val sb = StringBuilder()
        for (segment in message.segments) {
            if (segment is MessageSegment.Text) {
                sb.append(segment.text)
            } else {
                sb.append(PLACEHOLDER_SENTINEL).append(refs.size).append(PLACEHOLDER_SENTINEL)
                refs += segment
            }
        }
        return sb.toString() to refs
    }
}
