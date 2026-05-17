package top.zoyn.xkbot.command

import com.mojang.brigadier.exceptions.CommandSyntaxException
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.event.subscribe
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.UserSubject

/**
 * 消息派发器：把 [MessageEvent] 转成 Brigadier 可解析的字符串并 execute。
 *
 * 触发条件：消息文本以 [prefixes] 中任何一个开头。
 *
 * 处理消息段冲突的方式（对应 PLAN 6.2 节末尾）：
 * - 文本段直接拼接进 payload
 * - 非文本段（At、Image、Reply 等）替换成 `\u0000<index>\u0000` 占位符串，原始段挂在
 *   [CommandSource.segmentRefs] 上；自定义 ArgumentType 通过 [PLACEHOLDER_PATTERN]
 *   识别占位符并按索引回查段
 *
 * 选用 NUL 字符做哨兵是因为它在正常文本里几乎不会出现，且 Brigadier 默认 tokenizer 不会切分它。
 */
public class MessageDispatcher(
    private val eventBus: EventBus,
    private val commands: CommandRegistry,
    private val permissionService: PermissionService,
    private val prefixes: List<String>,
    private val insufficientMessage: String = "权限不足。",
) {

    private val logger = LoggerFactory.getLogger(MessageDispatcher::class.java)

    public fun start() {
        eventBus.subscribe<MessageEvent> { event -> onMessage(event) }
    }

    private suspend fun onMessage(event: MessageEvent) {
        val (rawWithPlaceholders, segmentRefs) = encodeWithPlaceholders(event.message)
        val raw = rawWithPlaceholders.trimStart()
        val matched = prefixes.firstOrNull { raw.startsWith(it) } ?: return
        val payload = raw.removePrefix(matched).trim()
        if (payload.isEmpty()) return

        val subject = when (event) {
            is GroupMessageEvent -> GroupMemberSubject(groupId = event.groupId, userId = event.senderId)
            else -> UserSubject(event.senderId)
        }
        val source: CommandSource = MessageCommandSource(
            bot = event.bot,
            event = event,
            subject = subject,
            permissionService = permissionService,
            segmentRefs = segmentRefs,
        )
        val parse = commands.dispatcher().parse(payload, source)
        if (parse.context.nodes.isEmpty()) {
            // 不是已注册的命令；忽略。
            return
        }
        try {
            commands.dispatcher().execute(parse)
        } catch (ex: CommandSyntaxException) {
            event.reply(ex.message ?: "命令解析失败")
        } catch (ex: Throwable) {
            logger.error("命令执行抛出异常: payload={}", payload, ex)
            event.reply("命令执行出错：${ex.message ?: ex.javaClass.simpleName}")
        }
    }

    public companion object {
        /** 占位符哨兵字符（NUL）。 */
        public const val PLACEHOLDER_SENTINEL: Char = '\u0000'

        /** 占位符正则：`\u0000<digits>\u0000`。 */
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
}
