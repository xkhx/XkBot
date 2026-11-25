package top.zoyn.xkbot.api.permission

import kotlinx.serialization.Serializable
import top.zoyn.xkbot.api.event.Event

/**
 * 权限变更事件（框架内建，由 Provider 在写操作成功后发布）。
 *
 * 字段都是值类型，可安全用于日志、消息队列与跨实例同步。
 */
@Serializable
public data class PermissionChangedEvent(
    public val kind: Kind,
    public val holderType: HolderType,
    /** QQ 号字符串或组名。 */
    public val holderId: String,
    /** 作用域存储表示：`0` = 全局，正数 = 群号。 */
    public val scope: Long,
    /** 节点类变更时的节点名。 */
    public val node: String? = null,
    /** 节点类变更时的值。 */
    public val value: Boolean? = null,
    /** 继承类变更时的父组名。 */
    public val parent: String? = null,
    /** 操作者 QQ（框架内部调用可为 null）。 */
    public val operator: Long? = null,
    override val timestamp: Long = System.currentTimeMillis(),
) : Event {

    public enum class Kind {
        NODE_SET,
        NODE_UNSET,
        PARENT_ADD,
        PARENT_REMOVE,
        GROUP_CREATE,
        GROUP_UPDATE,
        GROUP_DELETE,
        EXPIRED,
    }

    public enum class HolderType { USER, GROUP }
}
