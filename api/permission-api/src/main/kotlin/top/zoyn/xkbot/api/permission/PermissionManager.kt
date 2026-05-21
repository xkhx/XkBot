package top.zoyn.xkbot.api.permission

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 权限节点声明。
 */
@Serializable
public data class PermissionDeclaration(
    public val node: String,
    public val description: String = "",
    @SerialName("default") public val defaultValue: Boolean = false,
)

/**
 * 权限节点声明注册表。
 *
 * 不负责实际权限存储，仅记录元信息与默认值，供 [PermissionService] 在 Provider
 * 返回 [Tristate.UNDEFINED] 时兜底。
 */
public interface PermissionRegistry {
    public fun register(permission: PermissionDeclaration)
    /** 移除指定节点的权限声明。插件热卸载时由框架调用。 */
    public fun unregister(node: String) {}
    public fun defaultValue(node: String): Boolean?
    public fun all(): List<PermissionDeclaration>
}

/**
 * Permission 注册中心 facade。
 *
 * - 启动时由框架自动注册内置 `noop` provider。
 * - 插件可通过 [register] 在 `onLoad` 阶段注入自定义 provider。
 * - 框架按 `permission.provider` 配置 [activate] 对应实现。
 */
public interface PermissionManager {

    public fun register(provider: PermissionProvider)
    public fun unregister(id: String)
    public fun list(): List<PermissionProvider>
    public fun active(): PermissionProvider?

    /**
     * 激活指定 id 的 provider 并启动它。
     *
     * 调用者需要确保 [env] 中的配置子树仅给该 provider 使用。
     */
    public suspend fun activate(id: String, env: ProviderEnv): PermissionProvider

    /** 全局共享的高层权限服务。 */
    public val service: PermissionService
}
