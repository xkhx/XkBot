package top.zoyn.xkbot.api.command

import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionContextKeys
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject
import top.zoyn.xkbot.api.permission.permissionContext

/**
 * 命令源。
 *
 * 是 Brigadier `CommandDispatcher<CommandSource>` 的泛型参数。
 * 两种实现: 
 * - [MessageCommandSource]: 来自 OneBot 的群消息 / 私聊
 * - [ConsoleCommandSource]: 来自控制台 stdin
 *
 * DSL 的 `requires {}` 与 `executes {}` 都依赖这里的能力。
 *
 * 自定义 ArgumentType 通过 [segmentRefs] 回查原始消息段（控制台来源固定为空列表）。
 */
public sealed interface CommandSource {

    /** 用于 ArgumentType 回查的非文本段索引表；控制台为空。 */
    public val segmentRefs: List<MessageSegment>

    /**
     * 当前命令执行中提取到的 flag 参数。
     *
     * 由框架在 execute 预处理阶段写入，handler 中**只读**。
     * key 为 flag 名（不含 `-` 前缀），value 为 flag 值（boolean flag 值为 `"true"`）。
     *
     * 通过 [setFlags] 写入；该方法仅供框架内部使用，handler 中不应调用。
     */
    public val flags: Map<String, String>

    /**
     * 设置 flag 参数。**仅供框架内部调用**——业务代码不应使用此方法。
     *
     * Kotlin 的 `internal` 是模块级的，无法跨模块限定 setter 可见性，所以暴露为 public。
     */
    public fun setFlags(flags: Map<String, String>)

    /** 用于 `requires {}` 与权限校验的 subject；控制台默认 [ConsoleSubject]。 */
    public val subject: PermissionSubject

    /**
     * 命令源派生的默认权限上下文。
     *
     * 由实现类按消息来源自动填充: 
     * - [MessageCommandSource]: `bot=<botId>` + `channel=group/private`，群消息再加 `qq-group=<gid>`。
     * - [ConsoleCommandSource]: `channel=console`。
     *
     * 调用 [hasPermission] 时不带 ctx 的重载会用本字段；显式传 ctx 时与本字段做并集
     * （用户 ctx 优先: 相同 key 时用户值覆盖默认值）。
     *
     * provider 据此匹配带上下文的权限节点（xkperm 用 `qq-group` / `qq-role`）；其它实现可忽略。
     */
    public val defaultContext: ContextSet
        get() = ContextSet.EMPTY

    public suspend fun reply(message: Message)

    public suspend fun reply(text: String): Unit = reply(Message.text(text))

    public suspend fun hasPermission(node: String, ctx: ContextSet = defaultContext): Boolean
}

/**
 * 来自消息事件的命令源（群消息 / 私聊）。
 */
public class MessageCommandSource @JvmOverloads constructor(
    public val bot: Bot,
    public val event: MessageEvent,
    override val subject: PermissionSubject,
    private val permissionService: PermissionService,
    override val segmentRefs: List<MessageSegment> = emptyList(),
    initialFlags: Map<String, String> = emptyMap(),
    /**
     * 覆盖默认上下文。
     *
     * 命令派发会传入按 [event] 解析好的上下文（群身份缺失时已经查过一遍并缓存），
     * 避免同一事件重复查询；null 表示按事件现场推导。
     */
    private val contextOverride: ContextSet? = null,
) : CommandSource {
    public val sender: Sender = Sender(event.senderId, event.senderNickname)

    private var _flags: Map<String, String> = initialFlags
    override val flags: Map<String, String> get() = _flags

    override fun setFlags(flags: Map<String, String>) {
        _flags = flags
    }

    /**
     * 派生上下文: 
     * - `bot=<bot.id>`: 标识当前消息走哪个 Bot 账号收的，便于多 Bot 共存场景
     * - `channel=group / private`: 按 [event] 类型自动判定
     * - `qq-group=<gid>`: 仅 [GroupMessageEvent] 时附加
     */
    override val defaultContext: ContextSet = contextOverride ?: buildDefaultContext(bot, event)

    override suspend fun reply(message: Message): Unit = event.reply(message)

    override suspend fun reply(text: String): Unit = event.reply(text)

    override suspend fun hasPermission(node: String, ctx: ContextSet): Boolean {
        // 用户 ctx 与 defaultContext 合并，相同 key 时用户值优先（先放 default、再放用户的覆盖）
        val merged = if (ctx === defaultContext || ctx.entries.isEmpty()) {
            defaultContext
        } else {
            mergeContexts(defaultContext, ctx)
        }
        return permissionService.hasPermission(subject, node, merged)
    }

    private companion object {
        /**
         * 默认上下文：统一走 permission-api 的 [permissionContext]，保证命令侧与插件侧
         * 看到同一组上下文键（含 `qq-role`，xkperm 判定群身份组要用）。
         */
        private fun buildDefaultContext(bot: Bot, event: MessageEvent): ContextSet {
            val channel = if (event is GroupMessageEvent) "group" else "private"
            return event.permissionContext().with(PermissionContextKeys.CHANNEL, channel)
        }

        /** 合并: base 优先放入，再用 override 覆盖同 key（保证用户显式 ctx 取胜）。 */
        private fun mergeContexts(base: ContextSet, override: ContextSet): ContextSet {
            val keysInOverride = override.entries.map { it.first }.toSet()
            val baseFiltered = base.entries.filter { it.first !in keysInOverride }
            return ContextSet((baseFiltered + override.entries).toSet())
        }
    }
}

/**
 * 控制台命令源。
 *
 * - [hasPermission] 永远返回 true（控制台拥有最高权限，等同 OP）
 * - [reply] 走 [output] 回调，默认走 stdout
 * - [segmentRefs] 永远为空: 控制台输入不会带消息段
 *
 * 通过 [output] 把回复重定向到日志、文件等也可以，便于测试。
 *
 * 注意: sealed interface 实现必须放在同一模块。`core:console-impl` 的 `ConsoleCommandReader`
 * 直接复用本类，构造函数完全够用。
 */
public class ConsoleCommandSource(
    private val output: (String) -> Unit = ::println,
) : CommandSource {

    override val segmentRefs: List<MessageSegment> = emptyList()

    private var _flags: Map<String, String> = emptyMap()
    override val flags: Map<String, String> get() = _flags

    override fun setFlags(flags: Map<String, String>) {
        _flags = flags
    }

    override val subject: PermissionSubject = ConsoleSubject

    /** 控制台 ctx 仅 `channel=console`，留作权限节点限定（如 "仅控制台可执行"）。 */
    override val defaultContext: ContextSet = ContextSet.EMPTY.with("channel", "console")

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
 * 控制台命令源占位 subject: 用 QQ 号 0 表示"系统"，与真实用户不冲突。
 */
public val ConsoleSubject: PermissionSubject = UserSubject(0L)