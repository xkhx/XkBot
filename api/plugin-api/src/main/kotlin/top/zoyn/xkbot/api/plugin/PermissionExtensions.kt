package top.zoyn.xkbot.api.plugin

import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject
import top.zoyn.xkbot.api.permission.mergedResolvedPermissionContext
import top.zoyn.xkbot.api.permission.permissionSubject
import top.zoyn.xkbot.api.permission.resolvedPermissionSubject

/**
 * 事件场景下的权限检查便捷扩展。
 *
 * ## 在插件 `on<E> {}` handler 里（推荐，最简洁）
 *
 * 因为 handler 的 `this` 是 [XkBotPlugin]，可以直接: 
 * ```kotlin
 * on<GroupMessageEvent> { event ->
 *     if (event.hasPermission("myplugin.vip")) {
 *         event.reply("VIP")
 *     }
 * }
 * ```
 *
 * ## 在非插件场景（需手动传 service）
 *
 * ```kotlin
 * event.hasPermission(permissionService, "myplugin.vip")
 * ```
 */

/**
 * 在插件 handler 里直接 `event.hasPermission("node")`。
 *
 * 要求 `this`（dispatch receiver）是 [XkBotPlugin]——`on<E> {}` handler 自动满足。
 *
 * 群消息会带上群号与群身份，因此**群作用域授权会生效**；调用方传入的 [ctx] 与事件默认上下文
 * 合并，同一个 key 以调用方为准。
 */
public suspend fun XkBotPlugin.hasPermission(
    event: MessageEvent,
    node: String,
    ctx: ContextSet = ContextSet.EMPTY,
): Boolean {
    return context.permissionService.hasPermission(
        event.resolvedPermissionSubject(),
        node,
        event.mergedResolvedPermissionContext(ctx),
    )
}

/**
 * 在插件 handler 里直接 `event.hasPermission("node")`——以 MessageEvent 为 receiver 的写法。
 *
 * 需要在 [XkBotPlugin] 的成员/扩展作用域内调用（`on<E> {}` handler 自动满足）。
 *
 * @deprecated 直接写 `event.hasPermission("node")` 即可（见 [hasPermission]）。
 */
@Deprecated("用 event.hasPermission(node)", ReplaceWith("hasPermission(event, node, ctx)"))
public suspend fun XkBotPlugin.MessageEventPermission(event: MessageEvent, node: String, ctx: ContextSet = ContextSet.EMPTY): Boolean =
    hasPermission(event, node, ctx)

/**
 * 非插件场景: 手动传 [PermissionService]。
 *
 * 同样使用事件的默认上下文（含群号与身份），调用方可追加/覆盖。
 */
public suspend fun MessageEvent.hasPermission(
    service: PermissionService,
    node: String,
    ctx: ContextSet = ContextSet.EMPTY,
): Boolean {
    return service.hasPermission(resolvedPermissionSubject(), node, mergedResolvedPermissionContext(ctx))
}

/**
 * 获取消息发送者对应的 [PermissionSubject]。
 *
 * 群消息会返回带角色的 [GroupMemberSubject]，私聊返回 [UserSubject]。
 * 注意：本函数不能挂起，只用事件自带的 `senderRole`；需要「身份缺失时兜底查询」请用
 * [resolvedSenderSubject]。
 */
public fun MessageEvent.senderSubject(): PermissionSubject = permissionSubject()

/** 同 [senderSubject]，但群身份缺失时会查一次群成员信息（结果缓存 10 分钟）。 */
public suspend fun MessageEvent.resolvedSenderSubject(): PermissionSubject = resolvedPermissionSubject()
