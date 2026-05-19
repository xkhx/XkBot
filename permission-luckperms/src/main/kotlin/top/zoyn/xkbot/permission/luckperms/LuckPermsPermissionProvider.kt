package top.zoyn.xkbot.permission.luckperms

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionCapability
import top.zoyn.xkbot.api.permission.PermissionProvider
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate

/**
 * LuckPerms PermissionProvider。
 *
 * 阶段进度：
 * - **M6a**：仅实例化 [BotLuckPermsBootstrap]，验证 LP common 接口契约可被满足。
 * - **M6b-1**（当前）：通过 [LuckPermsRuntime] 在隔离 ClassLoader 中加载 LP `LuckPermsBootstrap`
 *   接口，验证 ClassLoader 隔离模型可工作；`check / setNode` 仍返回 UNDEFINED /
 *   `UnsupportedOperationException`，启动失败时退化到 noop 行为不让框架崩溃。
 * - **M6b-2 起（待办）**：通过 [LuckPermsRuntime.runOnIsolatedClassLoader] 在 lp-CL 中
 *   反射创建 `BotLuckPermsPlugin`，触发 LP `plugin.load() / enable()`，并把权限查询
 *   桥接到 LP 内部 API。
 */
public class LuckPermsPermissionProvider : PermissionProvider {

    private val logger = LoggerFactory.getLogger(LuckPermsPermissionProvider::class.java)
    private val mapper = LuckPermsSubjectMapper()

    private var runtime: LuckPermsRuntime? = null

    override val id: String = "luckperms"
    override val displayName: String = "LuckPerms（阶段 6b-2-A：lp-CL 含 LP common + 传递依赖；权限查询将在 M6b-2-B 启用）"

    override suspend fun start(env: ProviderEnv) {
        try {
            val attached = LuckPermsRuntime.attach(env)
            runtime = attached
            env.logger.info(
                "LuckPerms runtime attached (stage 6b-2-A: {} 个 jar 已挂入 lp-CL，含 LP common + 传递依赖；" +
                    "plugin.enable 与 check 桥接将在 M6b-2-B 启用，当前权限查询仍返回 UNDEFINED). " +
                    "data-dir={} version={} server-brand={} type={}",
                attached.urls.size,
                attached.bootstrap.dataDirectory,
                attached.bootstrap.version,
                attached.bootstrap.serverBrand,
                attached.bootstrap.type,
            )
        } catch (t: Throwable) {
            runtime = null
            env.logger.error(
                "LuckPerms runtime attach 失败：{}；退化到 noop 行为，请检查 :permission-luckperms 模块依赖与网络连通（首次启动需要从 maven 下载 LP 传递依赖）",
                t.message,
                t,
            )
        }
    }

    override suspend fun stop() {
        runCatching { runtime?.close() }
            .onFailure { logger.warn("LuckPerms runtime close 失败：{}", it.message, it) }
        runtime = null
        logger.debug("LuckPerms provider stop（阶段 6b-1：仅关闭隔离 CL 与 bootstrap 内部线程池）")
    }

    override suspend fun check(subject: PermissionSubject, node: String, ctx: ContextSet): Tristate = Tristate.UNDEFINED

    override suspend fun setNode(subject: PermissionSubject, node: String, value: Tristate, ctx: ContextSet) {
        throw UnsupportedOperationException("LuckPerms 适配器尚未实现写入（阶段 6b-2 起启用）")
    }

    override fun supports(capability: PermissionCapability): Boolean = false
}
