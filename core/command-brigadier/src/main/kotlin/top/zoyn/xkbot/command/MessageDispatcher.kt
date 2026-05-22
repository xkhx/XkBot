package top.zoyn.xkbot.command

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.dsl.MessagePayloadEncoding
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.event.subscribe
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.UserSubject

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
        registration = eventBus.subscribe<MessageEvent> { event -> onMessage(event) }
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
        when (val result = commands.execute(payload, source)) {
            is top.zoyn.xkbot.api.command.ExecuteResult.Executed -> Unit
            top.zoyn.xkbot.api.command.ExecuteResult.NotMatched -> Unit
            is top.zoyn.xkbot.api.command.ExecuteResult.Cooling -> Unit
            is top.zoyn.xkbot.api.command.ExecuteResult.Failed -> {
                val cause = result.cause
                if (cause is com.mojang.brigadier.exceptions.CommandSyntaxException) {
                    event.reply(cause.message ?: "命令解析失败")
                } else {
                    logger.error("命令执行抛出异常: payload={}", payload, cause)
                    event.reply("命令执行出错: ${cause.message ?: cause.javaClass.simpleName}")
                }
            }
        }
    }
}
