package top.zoyn.xkbot.permission

import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionCapability
import top.zoyn.xkbot.api.permission.PermissionProvider
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate

/**
 * 内置兜底 Provider: 所有查询返回 [Tristate.UNDEFINED]，写入抛 [UnsupportedOperationException]。
 *
 * 框架在启动时若 `permission.provider=noop` 会发出明显日志警告。
 */
public class NoopPermissionProvider : PermissionProvider {

    override val id: String = "noop"
    override val displayName: String = "Noop（无权限存储，仅默认值兜底）"

    override suspend fun start(env: ProviderEnv) {
        env.logger.warn("当前权限提供者为 noop: 所有需要权限的命令将依赖插件声明的默认值；生产环境请把 permission.provider 切换到 xkperm")
    }

    override suspend fun stop() {
        // no-op
    }

    override suspend fun check(subject: PermissionSubject, node: String, ctx: ContextSet): Tristate = Tristate.UNDEFINED

    override suspend fun setNode(subject: PermissionSubject, node: String, value: Tristate, ctx: ContextSet) {
        throw UnsupportedOperationException("noop provider 不支持写入权限节点")
    }

    override fun supports(capability: PermissionCapability): Boolean = false
}
