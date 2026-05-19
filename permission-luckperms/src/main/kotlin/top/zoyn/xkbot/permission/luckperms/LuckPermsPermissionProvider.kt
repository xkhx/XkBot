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
 * - **M6a**：仅实例化 bootstrap 骨架，验证 LP common 接口契约。
 * - **M6b-1**：lp-CL parent-last + 白名单，加载 LP `LuckPermsBootstrap` 接口。
 * - **M6b-2-A**：30+ 传递依赖落到 `data/luckperms/libs/`，全部挂入 lp-CL。
 * - **M6b-2-B-1（当前）**：自家适配器骨架 root 挂入 lp-CL；反射创建
 *   `BotLuckPermsBootstrap` / `BotLuckPermsPlugin`。**不**调 plugin.load/enable。
 *   `check / setNode` 仍 UNDEFINED / Unsupported；attach 失败时退化到 noop 行为。
 * - **M6b-2-B-2 起（待办）**：触发 LP `plugin.load() / enable()` + 反射桥接 `check`。
 */
public class LuckPermsPermissionProvider : PermissionProvider {

    private val logger = LoggerFactory.getLogger(LuckPermsPermissionProvider::class.java)
    private val mapper = LuckPermsSubjectMapper()

    private var runtime: LuckPermsRuntime? = null

    override val id: String = "luckperms"
    override val displayName: String =
        "LuckPerms（阶段 6b-2-B-1：lp-CL 已挂载适配器骨架；plugin.enable 未启动；权限查询将在 M6b-2-B-3 启用）"

    override suspend fun start(env: ProviderEnv) {
        try {
            val attached = LuckPermsRuntime.attach(env)
            runtime = attached
            env.logger.info(
                "LuckPerms runtime attached (stage 6b-2-B-1: {} 个 jar/root 已挂入 lp-CL；" +
                    "plugin.enable 未启动，check 仍返回 UNDEFINED). data-dir={} bootstrap-cl={} plugin-cl={}",
                attached.urls.size,
                env.dataDirectory.resolve("luckperms"),
                attached.bootstrapAny.javaClass.classLoader,
                attached.pluginAny.javaClass.classLoader,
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
        logger.debug("LuckPerms provider stop（阶段 6b-2-B-1：关闭隔离 CL + bootstrap/plugin 占位 shutdown）")
    }

    override suspend fun check(subject: PermissionSubject, node: String, ctx: ContextSet): Tristate = Tristate.UNDEFINED

    override suspend fun setNode(subject: PermissionSubject, node: String, value: Tristate, ctx: ContextSet) {
        throw UnsupportedOperationException("LuckPerms 适配器尚未实现写入（阶段 6b-3 起启用）")
    }

    override fun supports(capability: PermissionCapability): Boolean = false
}
