package top.zoyn.xkbot.api.permission

import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent

/**
 * 消息事件 → 权限主体 / 默认上下文。
 *
 * 统一在这里构造，避免各处自行拼 `UserSubject(event.senderId)` 而漏掉群作用域
 * （这是旧实现在插件侧「群内授权不生效」的根因）。
 */

/** 消息发送者对应的权限主体；群消息带群号与群身份。 */
public fun MessageEvent.permissionSubject(): PermissionSubject = when (this) {
    is GroupMessageEvent -> GroupMemberSubject(groupId, senderId, GroupRole.fromRaw(senderRole))
    is PrivateMessageEvent -> UserSubject(senderId)
}

/**
 * 默认上下文：`bot` / `qq-group` / `qq-role`。
 *
 * - `qq-group` 仅在群消息中出现，私聊不带（私聊只看全局作用域）；
 * - `qq-role` 仅在身份已知时写入，`UNKNOWN` 不写，避免把「不知道」当成「成员」传下去；
 * - `channel` 目前没有数据源，保留键名给后续协议扩展。
 */
public fun MessageEvent.permissionContext(): ContextSet {
    val base = ContextSet.EMPTY.with(PermissionContextKeys.BOT, bot.id.toString())
    if (this !is GroupMessageEvent) return base
    val withGroup = base.with(PermissionContextKeys.QQ_GROUP, groupId.toString())
    val role = GroupRole.fromRaw(senderRole)
    return if (role == GroupRole.UNKNOWN) withGroup
    else withGroup.with(PermissionContextKeys.QQ_ROLE, role.raw)
}

/** 把调用方传入的上下文叠加在事件默认上下文之上（同 key 以调用方为准）。 */
public fun MessageEvent.mergedPermissionContext(extra: ContextSet): ContextSet =
    if (extra.entries.isEmpty()) permissionContext()
    else ContextSet(permissionContext().entries + extra.entries)
