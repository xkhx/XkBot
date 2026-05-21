package top.zoyn.xkbot.api.permission

import kotlinx.serialization.Serializable
import top.zoyn.xkbot.api.event.Event

/**
 * 权限 Provider 桥接到 framework 的事件层。
 *
 * 让 framework 插件作者无须 import LP API 即可订阅权限相关变更（避免对 lp-CL only
 * 类型的依赖）。事件携带的字段都是值类型（String / List<String>），可以安全跨进程
 * （日志、消息队列、跨实例同步）。
 *
 * 当前已挂入: LuckPerms `NodeAddEvent / NodeRemoveEvent / NodeClearEvent` →
 * [LuckPermsNodeMutateEvent]（详见 `:permission-luckperms` 模块的 `LuckPermsEventBridge`）。
 *
 * 其他 Provider（noop / 自定义）可按需自行 publish 与 LP 兼容的事件。
 */
public sealed interface LuckPermsBridgeEvent : Event

/**
 * LP user / group 节点变更事件。
 *
 * @property targetType 目标类型: USER 或 GROUP
 * @property targetIdentifier USER 时为 LP 内部 UUID 字符串，GROUP 时为组名
 * @property changeKind 变更类型: ADD / REMOVE / CLEAR
 * @property nodesAfter 变更后 target 持有的全部节点 key 列表（不含 contexts）
 */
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
