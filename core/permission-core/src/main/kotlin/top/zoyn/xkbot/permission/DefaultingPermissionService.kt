package top.zoyn.xkbot.permission

import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.Holder
import top.zoyn.xkbot.api.permission.PermissionDeclaration
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.Tristate
import top.zoyn.xkbot.api.permission.PermissionProvider
import java.util.concurrent.ConcurrentHashMap

/** 内存权限声明注册表。 */
public class SimplePermissionRegistry : PermissionRegistry {
    private val map: MutableMap<String, PermissionDeclaration> = ConcurrentHashMap()

    override fun register(permission: PermissionDeclaration) {
        map[permission.node] = permission
    }

    override fun unregister(node: String) {
        map.remove(node)
    }

    override fun defaultValue(node: String): Boolean? = map[node]?.defaultValue

    override fun all(): List<PermissionDeclaration> = map.values.sortedBy { it.node }
}

/**
 * 把激活的 [PermissionProvider] 包装为业务层 [PermissionService]。
 *
 * 当 Provider 返回 [Tristate.UNDEFINED] 时回退到 [PermissionRegistry] 的默认值。
 */
public class DefaultingPermissionService(
    private val activeProvider: () -> PermissionProvider,
    private val registry: PermissionRegistry,
) : PermissionService {

    override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet): Boolean {
        val provider = activeProvider()
        return when (val result = provider.check(subject, node, ctx)) {
            Tristate.TRUE -> true
            Tristate.FALSE -> false
            Tristate.UNDEFINED -> registry.defaultValue(node) ?: false
        }
    }

    override suspend fun setPermission(subject: PermissionSubject, node: String, value: Boolean, ctx: ContextSet) {
        activeProvider().setNode(subject, node, Tristate.fromBoolean(value), ctx)
    }

    override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) {
        activeProvider().setNode(subject, node, Tristate.UNDEFINED, ctx)
    }

    /**
     * 把用户加入一个权限组（全局作用域）。
     *
     * 只在 Provider 提供 [PermissionAdmin] 时生效；不支持管理能力时返回 false（不抛异常，
     * 保持 `hasPermission` 的宽松语义）。
     */
    override suspend fun addParent(subject: PermissionSubject, group: String): Boolean {
        val admin = activeProvider().admin() ?: return false
        admin.addParent(Holder.User(subject.userId), group)
        return true
    }

    override suspend fun removeParent(subject: PermissionSubject, group: String): Boolean {
        val admin = activeProvider().admin() ?: return false
        return admin.removeParent(Holder.User(subject.userId), group)
    }
}
