package top.zoyn.xkbot.command

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.dsl.MessagePayloadEncoding
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.event.subscribe
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.resolvedPermissionContext
import top.zoyn.xkbot.api.permission.resolvedPermissionSubject

/**
 * 消息派发器: 把 [MessageEvent] 转成 Brigadier 可解析的字符串并 execute。
 *
 * 触发条件: 消息文本以 [prefixes] 中任何一个开头。
 *
 * 处理消息段冲突的方式（对应 PLAN 6.2 节末尾）: 见 [MessagePayloadEncoding] 的字符串编码方案。
 */
public class MessageDispatcher(
    private val eventBus: EventBus,
    private val commands: CommandRegistry,
    private val permissionService: PermissionService,
    private val prefixes: List<String>,
    private val insufficientMessage: String = "权限不足。",
) {

    private val logger = LoggerFactory.getLogger(MessageDispatcher::class.java)

    @Volatile
    private var registration: ListenerRegistration? = null

    /** 启动监听；重复调用以最后一次注册为准（前一次会被自动 unregister）。 */
    public fun start() {
        registration?.unregister()
        registration = eventBus.subscribe<MessageEvent>(EventPriority.NORMAL, receiveCancelled = true) { event -> onMessage(event) }
    }

    /**
     * 停止监听。可重复调用，已停止时为 no-op。
     *
     * 仅取消事件订阅；底层 [CommandRegistry] / [EventBus] 由调用方负责释放。
     */
    public fun stop() {
        val reg = registration ?: return
        runCatching { reg.unregister() }
            .onFailure { logger.warn("MessageDispatcher 取消订阅失败: {}", it.message) }
        registration = null
    }

    private fun String.trimCommandPrefixPadding(segmentRefs: List<MessageSegment>): String {
        var value = trimStart()
        // 只跳过开头的 Reply 占位符
        while (value.startsWith(MessagePayloadEncoding.PLACEHOLDER_SENTINEL)) {
            val end = value.indexOf(MessagePayloadEncoding.PLACEHOLDER_SENTINEL, startIndex = 1)
            if (end <= 0) break
            val idxStr = value.substring(1, end)
            val idx = idxStr.toIntOrNull() ?: break
            val seg = segmentRefs.getOrNull(idx) ?: break
            if (seg !is MessageSegment.Reply) break
            value = value.substring(end + 1).trimStart()
        }
        return value
    }

    private suspend fun onMessage(event: MessageEvent) {
        val (rawWithPlaceholders, segmentRefs) = MessagePayloadEncoding.encodeWithPlaceholders(event.message)
        val raw = rawWithPlaceholders.trimCommandPrefixPadding(segmentRefs)
        val matched = prefixes.firstOrNull { raw.startsWith(it) } ?: return
        val payload = raw.removePrefix(matched).trim()
        if (payload.isEmpty()) return

        // 统一走 permission-api 的构造：群消息会带上群身份（角色），供 xkperm 判定身份组。
        // 网关没下发 sender.role 时这里会查一次群成员信息并缓存（见 resolveRole）。
        val subject = event.resolvedPermissionSubject()
        val source: CommandSource = MessageCommandSource(
            bot = event.bot,
            event = event,
            subject = subject,
            permissionService = permissionService,
            segmentRefs = segmentRefs,
            contextOverride = event.resolvedPermissionContext(),
        )
        when (val result = commands.execute(payload, source)) {
            is top.zoyn.xkbot.api.command.ExecuteResult.Executed -> Unit
            top.zoyn.xkbot.api.command.ExecuteResult.NotMatched -> Unit
            is top.zoyn.xkbot.api.command.ExecuteResult.Cooling -> Unit
            is top.zoyn.xkbot.api.command.ExecuteResult.Failed -> {
                val cause = result.cause
                if (cause is com.mojang.brigadier.exceptions.CommandSyntaxException) {
                    event.reply(translateError(cause.message ?: "命令解析失败"))
                } else {
                    logger.error("命令执行抛出异常: payload={}", payload, cause)
                    event.reply("命令执行出错: ${cause.message ?: cause.javaClass.simpleName}")
                }
            }
        }
    }

    /**
     * 将 Brigadier 英文错误信息翻译为中文。
     *
     * 把所有规则都跑一遍替换（而不是匹配到第一个就返回），这样
     * `Could not parse command: Invalid integer 'xx'` 这种嵌套消息
     * 会先被里层规则替换为 `Could not parse command: 无效的整数 'xx'`，
     * 再被外层兜底替换为 `命令解析失败: 无效的整数 'xx'`。
     */
    private fun translateError(message: String): String {
        var result = message
        for ((pattern, replacement) in ERROR_TRANSLATIONS) {
            result = pattern.replace(result, replacement)
        }
        return result
    }

    private companion object {
        /** 错误翻译规则：正则 → 替换模板。具体规则在前，兜底规则在后。 */
        private val ERROR_TRANSLATIONS: List<Pair<Regex, String>> = listOf(
            Regex("Unknown command") to "未知命令",
            Regex("Incorrect argument for command") to "命令参数错误",
            Regex("Expected whitespace to end one argument, but found trailing data") to "参数过多，存在多余的输入",
            Regex("Invalid integer '(.+?)'") to "无效的整数 '$1'",
            Regex("Expected integer") to "需要输入整数",
            Regex("Invalid long '(.+?)'") to "无效的数字 '$1'",
            Regex("Expected long") to "需要输入数字",
            Regex("Invalid double '(.+?)'") to "无效的小数 '$1'",
            Regex("Expected double") to "需要输入小数",
            Regex("Invalid float '(.+?)'") to "无效的小数 '$1'",
            Regex("Expected float") to "需要输入小数",
            Regex("Invalid bool, expected true or false but found '(.+?)'") to "无效的布尔值，需要 true 或 false，得到 '$1'",
            Regex("Expected bool") to "需要输入布尔值",
            Regex("Integer must not be less than (-?\\d+), found (-?\\d+)") to "数字不能小于 $1，当前值 $2",
            Regex("Integer must not be more than (-?\\d+), found (-?\\d+)") to "数字不能大于 $1，当前值 $2",
            Regex("Long must not be less than (-?\\d+), found (-?\\d+)") to "数字不能小于 $1，当前值 $2",
            Regex("Long must not be more than (-?\\d+), found (-?\\d+)") to "数字不能大于 $1，当前值 $2",
            Regex("Double must not be less than (.+?), found (.+)") to "数字不能小于 $1，当前值 $2",
            Regex("Double must not be more than (.+?), found (.+)") to "数字不能大于 $1，当前值 $2",
            Regex("Float must not be less than (.+?), found (.+)") to "数字不能小于 $1，当前值 $2",
            Regex("Float must not be more than (.+?), found (.+)") to "数字不能大于 $1，当前值 $2",
            Regex("Expected quote to start a string") to "需要引号开头的字符串",
            Regex("Unclosed quoted string") to "未闭合的引号",
            Regex("Invalid escape sequence '(.+?)' in quoted string") to "无效的转义字符 '$1'",
            Regex("Expected '(.+?)'") to "需要 '$1'",
            Regex("Expected literal (.+)") to "未知的子命令: $1",
            // 兜底规则: 必须放在最后，否则会吞掉前面的具体错误
            Regex("Could not parse command: (.+)") to "命令解析失败: $1",
        )
    }
}
