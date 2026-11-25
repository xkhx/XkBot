package top.zoyn.xkbot.api.permission

import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import java.util.concurrent.ConcurrentHashMap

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

// ---------------------------------------------------------------------------
// 群身份兜底：事件没带 senderRole 时查一次群成员信息（带缓存）
// ---------------------------------------------------------------------------

/** 命中角色的缓存时长；查不到（含协议不支持）时用更短的 TTL，避免每句话都打一次 API。 */
private const val ROLE_CACHE_TTL_MS: Long = 10 * 60_000L
private const val ROLE_MISS_TTL_MS: Long = 60_000L

private class CachedRole(val role: GroupRole, val expiresAt: Long)

/** key = (botId, groupId, userId) */
private val roleCache: ConcurrentHashMap<Triple<Long, Long, Long>, CachedRole> = ConcurrentHashMap()

/** 清空角色缓存（测试或换 Bot 场景用）。 */
public fun clearResolvedRoleCache() {
    roleCache.clear()
}

/**
 * 群消息里发送者的群身份。
 *
 * 优先用事件自带的 `senderRole`（OneBot v11 群消息的 `sender.role`）；为空或是未知值时，
 * 回退调用 `getGroupMemberInfo` 查一次，结果按 (bot, 群, 用户) 缓存：
 * - 查到角色缓存 10 分钟；
 * - 查不到（协议不支持 / API 失败 / 仍未知）缓存 1 分钟，避免每条消息都打一次接口。
 *
 * 私聊恒为 [GroupRole.UNKNOWN]。
 */
public suspend fun MessageEvent.resolveRole(now: Long = System.currentTimeMillis()): GroupRole {
    if (this !is GroupMessageEvent) return GroupRole.UNKNOWN
    val fromEvent = GroupRole.fromRaw(senderRole)
    if (fromEvent != GroupRole.UNKNOWN) return fromEvent

    val key = Triple(bot.id, groupId, senderId)
    roleCache[key]?.let { if (it.expiresAt > now) return it.role }

    val member = runCatching { bot.client.getGroupMemberInfo(groupId, senderId) }.getOrNull()
    val role = GroupRole.fromRaw(member?.role?.raw)
    val ttl = if (role == GroupRole.UNKNOWN) ROLE_MISS_TTL_MS else ROLE_CACHE_TTL_MS
    roleCache[key] = CachedRole(role, now + ttl)
    return role
}

/**
 * 同 [permissionSubject]，但群身份缺失时会去查一次（见 [resolveRole]）。
 *
 * 命令派发与插件的 `hasPermission` 走这个版本，保证网关没下发 `sender.role` 时
 * `qq.owner` / `qq.admin` 身份组仍然生效。
 */
public suspend fun MessageEvent.resolvedPermissionSubject(): PermissionSubject = when (this) {
    is GroupMessageEvent -> GroupMemberSubject(groupId, senderId, resolveRole())
    is PrivateMessageEvent -> UserSubject(senderId)
}

/** 同 [permissionContext]，但群身份缺失时会去查一次。 */
public suspend fun MessageEvent.resolvedPermissionContext(): ContextSet {
    val base = ContextSet.EMPTY.with(PermissionContextKeys.BOT, bot.id.toString())
    if (this !is GroupMessageEvent) return base
    val withGroup = base.with(PermissionContextKeys.QQ_GROUP, groupId.toString())
    val role = resolveRole()
    return if (role == GroupRole.UNKNOWN) withGroup
    else withGroup.with(PermissionContextKeys.QQ_ROLE, role.raw)
}

/** 同 [mergedPermissionContext]，但群身份缺失时会去查一次。 */
public suspend fun MessageEvent.mergedResolvedPermissionContext(extra: ContextSet): ContextSet {
    val base = resolvedPermissionContext()
    return if (extra.entries.isEmpty()) base
    else ContextSet(base.entries + extra.entries)
}
