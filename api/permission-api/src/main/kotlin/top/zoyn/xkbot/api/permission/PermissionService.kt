package top.zoyn.xkbot.api.permission

/**
 * 业务层使用的高层权限服务，组合 [PermissionProvider] 与 [PermissionRegistry]
 * 的默认值兜底逻辑。命令系统的 `requires {}` 通过该接口工作。
 */
public interface PermissionService {

    public suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet = ContextSet.EMPTY): Boolean

    public suspend fun setPermission(
        subject: PermissionSubject,
        node: String,
        value: Boolean,
        ctx: ContextSet = ContextSet.EMPTY,
    )

    public suspend fun unsetPermission(
        subject: PermissionSubject,
        node: String,
        ctx: ContextSet = ContextSet.EMPTY,
    )

    public suspend fun addParent(subject: PermissionSubject, group: String): Boolean = false
    public suspend fun removeParent(subject: PermissionSubject, group: String): Boolean = false
}
