package top.zoyn.xkbot.api.permission

import kotlinx.serialization.Serializable
import top.zoyn.xkbot.api.event.Event

/**
 * 权限 Provider 桥接到 framework 的事件层（**已弃用**）。
 *
 * xkperm 取代 LuckPerms 后，新代码请订阅 [PermissionChangedEvent]。
 * 这里仅为了**不破坏已编译的老插件**而保留类型本身：插件 jar 里若引用了
 * [LuckPermsBridgeEvent] / [LuckPermsNodeMutateEvent]，升级框架后仍能加载（不会再被发布）。
 */
@Deprecated("LuckPerms 已移除，改用 PermissionChangedEvent", ReplaceWith("PermissionChangedEvent"))
public sealed interface LuckPermsBridgeEvent : Event

/** 见 [LuckPermsBridgeEvent] 的弃用说明。 */
@Suppress("DEPRECATION")
@Deprecated("LuckPerms 已移除，改用 PermissionChangedEvent", ReplaceWith("PermissionChangedEvent"))
@Serializable
public data class LuckPermsNodeMutateEvent(
    public val targetType: TargetType,
    public val targetIdentifier: String,
    public val changeKind: ChangeKind,
    public val nodesAfter: List<String>,
    override val timestamp: Long = System.currentTimeMillis(),
) : LuckPermsBridgeEvent {

    public enum class TargetType { USER, GROUP }
    public enum class ChangeKind { ADD, REMOVE, CLEAR }
}
