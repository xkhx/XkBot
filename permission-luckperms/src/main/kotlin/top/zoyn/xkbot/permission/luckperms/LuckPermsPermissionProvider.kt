package top.zoyn.xkbot.permission.luckperms

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionCapability
import top.zoyn.xkbot.api.permission.PermissionProvider
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate
import java.util.UUID

/**
 * LuckPerms PermissionProvider。
 *
 * 阶段进度：
 * - **M6a**：仅实例化 bootstrap 骨架，验证 LP common 接口契约。
 * - **M6b-1**：lp-CL parent-last + 白名单，加载 LP `LuckPermsBootstrap` 接口。
 * - **M6b-2-A**：30+ 传递依赖落到 `data/luckperms/libs/`，全部挂入 lp-CL。
 * - **M6b-2-B-1**：自家适配器骨架 root 挂入 lp-CL；反射创建 bootstrap / plugin。
 * - **M6b-2-B-2**：触发 LP `plugin.load() / enable()`（H2 / 配置 / API 注册全跑过）。
 * - **M6b-2-B-3（当前）**：[check] 桥接到 LP `UserManager.loadUser` + `getCachedData`；
 *   `setNode` 仍 Unsupported（M6b-3）。
 */
public class LuckPermsPermissionProvider : PermissionProvider {

    private val logger = LoggerFactory.getLogger(LuckPermsPermissionProvider::class.java)
    private val mapper = LuckPermsSubjectMapper()

    private var runtime: LuckPermsRuntime? = null

    /** 反射缓存，避免每次 check 都 getMethod。 */
    @Volatile
    private var checkPermissionMethod: java.lang.reflect.Method? = null

    override val id: String = "luckperms"
    override val displayName: String =
        "LuckPerms（阶段 6b-2-B 完成：plugin.enable 已启动；check 走 LP 内部；setNode 与 ContextCalculator 留 M6b-3）"

    override suspend fun start(env: ProviderEnv) {
        try {
            val attached = LuckPermsRuntime.attach(env)
            runtime = attached
            checkPermissionMethod = attached.pluginAny.javaClass.getMethod(
                "checkPermission",
                UUID::class.java,
                String::class.java,
                Map::class.java,
            )
            env.logger.info(
                "LuckPerms runtime attached (stage 6b-2-B-3: {} 个 jar/root 已挂入 lp-CL；" +
                    "plugin.enable 完成；check 已桥接到 LP 内部). data-dir={} bootstrap-cl={} plugin-cl={}",
                attached.urls.size,
                env.dataDirectory.resolve("luckperms"),
                attached.bootstrapAny.javaClass.classLoader,
                attached.pluginAny.javaClass.classLoader,
            )
        } catch (t: Throwable) {
            runtime = null
            checkPermissionMethod = null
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
        checkPermissionMethod = null
        logger.debug("LuckPerms provider stop（阶段 6b-2-B-3：disable + 关闭隔离 CL）")
    }

    override suspend fun check(subject: PermissionSubject, node: String, ctx: ContextSet): Tristate {
        val rt = runtime ?: return Tristate.UNDEFINED
        val method = checkPermissionMethod ?: return Tristate.UNDEFINED

        val uuid = mapper.uuidOf(subject)
        val ctxs: Map<String, String> = mapper.contextsOf(subject, ctx).toMap()

        return runCatching {
            val ret = rt.runOnIsolatedClassLoader { method.invoke(rt.pluginAny, uuid, node, ctxs) as String }
            // LP `Tristate.name()` 与 framework `Tristate.name` 同枚举命名（TRUE / FALSE / UNDEFINED）
            Tristate.valueOf(ret)
        }.getOrElse { e ->
            // 反射 InvocationTargetException 的 cause 才是真正异常
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            logger.warn("LP check 失败 node={} subject={} err={}", node, subject, cause.message, cause)
            Tristate.UNDEFINED
        }
    }

    override suspend fun setNode(subject: PermissionSubject, node: String, value: Tristate, ctx: ContextSet) {
        throw UnsupportedOperationException("LuckPerms 适配器尚未实现写入（阶段 6b-3 起启用）")
    }

    override fun supports(capability: PermissionCapability): Boolean = false
}

