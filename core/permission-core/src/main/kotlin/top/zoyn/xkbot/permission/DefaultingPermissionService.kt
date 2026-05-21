package top.zoyn.xkbot.permission

import top.zoyn.xkbot.api.permission.ContextSet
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
}
