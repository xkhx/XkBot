package top.zoyn.xkbot.api.plugin

import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject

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
 */
public suspend fun XkBotPlugin.hasPermission(
    event: MessageEvent,
    node: String,
    ctx: ContextSet = ContextSet.EMPTY,
): Boolean {
    return context.permissionService.hasPermission(UserSubject(event.senderId), node, ctx)
}

/**
 * 在插件 handler 里直接 `event.hasPermission("node")`——以 MessageEvent 为 receiver 的写法。
 *
 * 需要在 [XkBotPlugin] 的成员/扩展作用域内调用（`on<E> {}` handler 自动满足）。
 */
public suspend fun XkBotPlugin.MessageEventPermission(event: MessageEvent, node: String, ctx: ContextSet = ContextSet.EMPTY): Boolean =
    context.permissionService.hasPermission(UserSubject(event.senderId), node, ctx)

/**
 * 非插件场景: 手动传 [PermissionService]。
 */
public suspend fun MessageEvent.hasPermission(
    service: PermissionService,
    node: String,
    ctx: ContextSet = ContextSet.EMPTY,
): Boolean {
    return service.hasPermission(senderSubject(), node, ctx)
}

/**
 * 获取消息发送者对应的 [PermissionSubject]。
 */
public fun MessageEvent.senderSubject(): PermissionSubject = UserSubject(senderId)
