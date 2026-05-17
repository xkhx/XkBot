package top.zoyn.xkbot.api.command

import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject

/**
 * 命令源。
 *
 * 是 Brigadier `CommandDispatcher<CommandSource>` 的泛型参数。
 * 两种实现：
 * - [MessageCommandSource]：来自 OneBot 的群消息 / 私聊
 * - [ConsoleCommandSource]：来自控制台 stdin
 *
 * DSL 的 `requires {}` 与 `executes {}` 都依赖这里的能力。
 *
 * 自定义 ArgumentType 通过 [segmentRefs] 回查原始消息段（控制台来源固定为空列表）。
 */
public sealed interface CommandSource {

    /** 用于 ArgumentType 回查的非文本段索引表；控制台为空。 */
    public val segmentRefs: List<MessageSegment>

    /** 用于 `requires {}` 与权限校验的 subject；控制台默认 [ConsoleSubject]。 */
    public val subject: PermissionSubject

    public suspend fun reply(message: Message)

    public suspend fun reply(text: String): Unit = reply(Message.text(text))

    public suspend fun hasPermission(node: String, ctx: ContextSet = ContextSet.EMPTY): Boolean
}

/**
 * 来自消息事件的命令源（群消息 / 私聊）。
 */
public class MessageCommandSource(
    public val bot: Bot,
    public val event: MessageEvent,
    override val subject: PermissionSubject,
    private val permissionService: PermissionService,
    override val segmentRefs: List<MessageSegment> = emptyList(),
) : CommandSource {
    public val sender: Sender = Sender(event.senderId, event.senderNickname)

    override suspend fun reply(message: Message): Unit = event.reply(message)

    override suspend fun reply(text: String): Unit = event.reply(text)

    override suspend fun hasPermission(node: String, ctx: ContextSet): Boolean =
        permissionService.hasPermission(subject, node, ctx)
}

/**
 * 控制台命令源。
 *
 * - [hasPermission] 永远返回 true（控制台拥有最高权限，等同 OP）
 * - [reply] 走 [output] 回调，默认走 stdout
 * - [segmentRefs] 永远为空：控制台输入不会带消息段
 *
 * 通过 [output] 把回复重定向到日志、文件等也可以，便于测试。
 *
 * 注意：sealed interface 实现必须放在同一模块。`core:console-impl` 的 `ConsoleCommandReader`
 * 直接复用本类，构造函数完全够用。
 */
public class ConsoleCommandSource(
    private val output: (String) -> Unit = ::println,
) : CommandSource {

    override val segmentRefs: List<MessageSegment> = emptyList()

    override val subject: PermissionSubject = ConsoleSubject

    override suspend fun reply(message: Message) {
        // 控制台只能渲染文本；非文本段用 contentToString 的 CQ 占位
        output(message.contentToString())
    }

    override suspend fun reply(text: String) {
        output(text)
    }

    override suspend fun hasPermission(node: String, ctx: ContextSet): Boolean = true
}

/** 命令源的发送者快照。 */
public data class Sender(
    public val qq: Long,
    public val nickname: String?,
)

/**
 * 控制台命令源占位 subject：用 QQ 号 0 表示"系统"，与真实用户不冲突。
 */
public val ConsoleSubject: PermissionSubject = UserSubject(0L)