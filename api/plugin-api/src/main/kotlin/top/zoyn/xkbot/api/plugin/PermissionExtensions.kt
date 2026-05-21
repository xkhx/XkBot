package top.zoyn.xkbot.api.plugin

import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.MessageEvent
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject

/**
 * 事件场景下的权限检查便捷扩展。
 *
 * 让插件作者在事件 handler 里直接写 `event.hasPermission(permissionService, "node")`
 * 而不用手动构造 `UserSubject` + 调 `permissionService.hasPermission(...)`。
 *
 * 用法：
 * ```kotlin
 * on<GroupMessageEvent> { event ->
 *     if (event.hasPermission(context.permissionService, "myplugin.vip")) {
 *         event.reply("VIP 专属功能")
 *     }
 * }
 * ```
 */

/**
 * 检查消息发送者是否拥有指定权限。
 *
 * @param service 权限服务（通常从 `context.permissionService` 获取）
 * @param node 权限节点
 * @param ctx 上下文集合，默认为空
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
 *
 * - [GroupMessageEvent]：返回 [UserSubject]（按 senderId）
 * - [top.zoyn.xkbot.api.event.PrivateMessageEvent]：返回 [UserSubject]（按 senderId）
 */
public fun MessageEvent.senderSubject(): PermissionSubject = UserSubject(senderId)
