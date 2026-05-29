package top.zoyn.xkbot.api.event

import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.ForwardNode
import top.zoyn.xkbot.api.message.Message

/** 框架内所有事件的根接口。 */
public interface Event {
    public val timestamp: Long
}

/** 与某个 Bot 关联的事件。 */
public interface BotEvent : Event {
    public val bot: Bot
}

// ---------------------------------------------------------------------------
// 消息事件
// ---------------------------------------------------------------------------

/**
 * 消息事件基础接口。第一版仅区分群消息 / 私聊消息。
 */
public sealed interface MessageEvent : BotEvent {
    public val senderId: Long
    public val senderNickname: String?
    public val message: Message
    public val messageId: String

    public val client: BotClient get() = bot.client

    public suspend fun reply(message: Message)

    public suspend fun reply(text: String): Unit = reply(Message.text(text))

    /**
     * 回复合并转发消息。自动判断群聊/私聊调用对应方法。
     *
     * ```kotlin
     * on<GroupMessageEvent> { event ->
     *     event.replyForward(listOf(
     *         ForwardNode(12345L, "星空", Message.text("第一条")),
     *         ForwardNode(12345L, "星空", Message.text("第二条")),
     *     ))
     * }
     * ```
     */
    public suspend fun replyForward(nodes: List<ForwardNode>)
}

/** 群消息。 */
public data class GroupMessageEvent(
    override val bot: Bot,
    public val groupId: Long,
    override val senderId: Long,
    override val senderNickname: String?,
    override val message: Message,
    override val messageId: String,
    override val timestamp: Long = System.currentTimeMillis(),
) : MessageEvent {
    override suspend fun reply(message: Message) {
        bot.client.sendGroupMessage(groupId, message)
    }

    override suspend fun replyForward(nodes: List<ForwardNode>) {
        bot.client.sendGroupForwardMsg(groupId, nodes)
    }
}

/** 私聊消息。 */
public data class PrivateMessageEvent(
    override val bot: Bot,
    override val senderId: Long,
    override val senderNickname: String?,
    override val message: Message,
    override val messageId: String,
    override val timestamp: Long = System.currentTimeMillis(),
) : MessageEvent {
    override suspend fun reply(message: Message) {
        bot.client.sendPrivateMessage(senderId, message)
    }

    override suspend fun replyForward(nodes: List<ForwardNode>) {
        bot.client.sendPrivateForwardMsg(senderId, nodes)
    }
}

// ---------------------------------------------------------------------------
// 通知事件（NoticeEvent）
//
// 对应 OneBot v11 `post_type=notice`。子类型枚举遇到未知值落 [UNKNOWN]，
// 不抛异常，避免协议实现差异（go-cqhttp / Lagrange / NapCat）让框架挂掉。
// ---------------------------------------------------------------------------

public sealed interface NoticeEvent : BotEvent

/** 群成员增加（入群）。 */
public data class GroupIncreaseEvent(
    override val bot: Bot,
    public val groupId: Long,
    public val userId: Long,
    /** 邀请人 / 同意人；自己邀请自己时与 [userId] 相同。 */
    public val operatorId: Long,
    public val subType: SubType,
    override val timestamp: Long = System.currentTimeMillis(),
) : NoticeEvent {
    public enum class SubType { APPROVE, INVITE, UNKNOWN }
}

/** 群成员减少（退群 / 被踢）。 */
public data class GroupDecreaseEvent(
    override val bot: Bot,
    public val groupId: Long,
    public val userId: Long,
    public val operatorId: Long,
    public val subType: SubType,
    override val timestamp: Long = System.currentTimeMillis(),
) : NoticeEvent {
    public enum class SubType { LEAVE, KICK, KICK_ME, UNKNOWN }
}

/** 群消息撤回。 */
public data class GroupMessageRecallEvent(
    override val bot: Bot,
    public val groupId: Long,
    public val userId: Long,
    public val operatorId: Long,
    public val messageId: String,
    /**
     * 被撤回的原消息内容。框架按 `messageId` 从近期消息缓存（10 分钟 / 2000 条）回查；
     * 缓存命中即填充，未命中（消息超出窗口、框架重启、缓存被驱逐）为 null。
     * 用于"防撤回"类插件直接拿到原文。
     */
    public val originalMessage: top.zoyn.xkbot.api.message.Message? = null,
    override val timestamp: Long = System.currentTimeMillis(),
) : NoticeEvent

/** 私聊消息撤回。 */
public data class PrivateMessageRecallEvent(
    override val bot: Bot,
    public val userId: Long,
    public val messageId: String,
    /** 见 [GroupMessageRecallEvent.originalMessage]。 */
    public val originalMessage: top.zoyn.xkbot.api.message.Message? = null,
    override val timestamp: Long = System.currentTimeMillis(),
) : NoticeEvent

/**
 * 群禁言 / 解禁。
 *
 * - [userId] 为 0 表示全员禁言开关；其它值表示对应成员被禁言/解禁
 * - [durationSeconds] 为 0 表示解禁，否则为禁言时长
 */
public data class GroupMuteEvent(
    override val bot: Bot,
    public val groupId: Long,
    public val userId: Long,
    public val operatorId: Long,
    public val durationSeconds: Long,
    override val timestamp: Long = System.currentTimeMillis(),
) : NoticeEvent

/** 群管理员变动。 */
public data class GroupAdminChangeEvent(
    override val bot: Bot,
    public val groupId: Long,
    public val userId: Long,
    public val subType: SubType,
    override val timestamp: Long = System.currentTimeMillis(),
) : NoticeEvent {
    public enum class SubType { SET, UNSET, UNKNOWN }
}

// ---------------------------------------------------------------------------
// 请求事件（RequestEvent）
//
// `flag` 是 OneBot 给的处理凭据（opaque 字符串），原样透传给底层 set_*_add_request。
// `accept` / `reject` 直接桥到 [BotClient]，插件作者无需关心底层动作名。
// ---------------------------------------------------------------------------

public sealed interface RequestEvent : BotEvent {
    /** OneBot 处理凭据。 */
    public val flag: String

    /** 同意请求。 */
    public suspend fun accept(reason: String? = null)

    /** 拒绝请求。 */
    public suspend fun reject(reason: String? = null)
}

/** 加好友请求。 */
public data class FriendRequestEvent(
    override val bot: Bot,
    public val userId: Long,
    public val comment: String,
    override val flag: String,
    override val timestamp: Long = System.currentTimeMillis(),
) : RequestEvent {
    override suspend fun accept(reason: String?) {
        bot.client.handleFriendRequest(flag, approve = true, remark = reason)
    }

    override suspend fun reject(reason: String?) {
        bot.client.handleFriendRequest(flag, approve = false, remark = reason)
    }
}

/** 加群请求 / 邀请。 */
public data class GroupRequestEvent(
    override val bot: Bot,
    public val groupId: Long,
    public val userId: Long,
    public val subType: SubType,
    public val comment: String,
    override val flag: String,
    override val timestamp: Long = System.currentTimeMillis(),
) : RequestEvent {
    public enum class SubType(public val raw: String) {
        ADD("add"), INVITE("invite"), UNKNOWN("");
    }

    override suspend fun accept(reason: String?) {
        bot.client.handleGroupRequest(flag, subType.raw, approve = true, reason = reason)
    }

    override suspend fun reject(reason: String?) {
        bot.client.handleGroupRequest(flag, subType.raw, approve = false, reason = reason)
    }
}

// ---------------------------------------------------------------------------
// 元事件（MetaEvent）
//
// OneBot 心跳（meta_event_type=heartbeat）由协议层 fast-path 丢弃，不发布到 EventBus；
// 这里只覆盖 lifecycle。
// ---------------------------------------------------------------------------

public sealed interface MetaEvent : BotEvent

/** Bot 连接生命周期。 */
public data class BotLifecycleEvent(
    override val bot: Bot,
    public val subType: SubType,
    override val timestamp: Long = System.currentTimeMillis(),
) : MetaEvent {
    public enum class SubType { ENABLE, DISABLE, CONNECT, UNKNOWN }
}

// ---------------------------------------------------------------------------
// 框架事件
// ---------------------------------------------------------------------------

/** 插件抛出未处理异常时框架发布的事件。 */
public data class PluginErrorEvent(
    public val pluginId: String,
    public val cause: Throwable,
    override val timestamp: Long = System.currentTimeMillis(),
) : Event

// ---------------------------------------------------------------------------
// 冷却埋点事件
//
// 每次命令派发触及节点链上的冷却规则时，框架发布如下事件之一: 
// - [CooldownPassEvent]: predict 通过、即将 commit + execute
// - [CooldownHitEvent]: predict 至少一桶拒绝；handle/remainMillis 是剩余时间最长的那条
//
// 字段命名与 PLAN-revision-001.md §2.5 中"标签 name / scope / botId / command"对齐。
// 接入 metrics 系统的插件可订阅这两个事件做统计。
// ---------------------------------------------------------------------------

/** 命令冷却派发的通用事件父类，承载冷却派发的上下文标签。 */
public sealed interface CooldownDispatchEvent : Event {
    /** 触及的最深规则名（passed 时取最后一条；hit 时取剩余最长那条）。 */
    public val ruleName: String

    /** 触及规则的作用域名字（USER / GROUP / GLOBAL / BOT / CUSTOM）；具名共享冷却时为 "NAMED"。 */
    public val scope: String

    /** Bot id；控制台 / 无 bot 时为 0L。 */
    public val botId: Long

    /** 命令 path，如 `admin op`。 */
    public val command: String
}

/** 命令冷却 predict 通过。 */
public data class CooldownPassEvent(
    override val ruleName: String,
    override val scope: String,
    override val botId: Long,
    override val command: String,
    override val timestamp: Long = System.currentTimeMillis(),
) : CooldownDispatchEvent

/** 命令冷却 predict 命中至少一桶拒绝；[remainMillis] 是剩余时间最长那条桶的剩余毫秒数。 */
public data class CooldownHitEvent(
    override val ruleName: String,
    override val scope: String,
    override val botId: Long,
    override val command: String,
    public val remainMillis: Long,
    override val timestamp: Long = System.currentTimeMillis(),
) : CooldownDispatchEvent
