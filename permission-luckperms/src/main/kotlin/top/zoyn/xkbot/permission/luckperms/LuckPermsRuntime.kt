package top.zoyn.xkbot.permission.luckperms

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ProviderEnv
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path

/**
 * LuckPerms 运行时编排: 把适配器骨架（lp-CL 的 `BotLuckPermsBootstrap` / `BotLuckPermsPlugin`）
 * 与 [LuckPermsIsolatedClassLoader] / [LuckPermsDependencyResolver] 三者组合起来。
 *
 * 阶段进度: 
 * - **M6b-1（已落地）**: lp-CL parent-last + 白名单只挂 LP `common.jar`，自验
 *   `loadClass(LuckPermsBootstrap)` 成功。
 * - **M6b-2-A（已落地）**: 通过 [LuckPermsDependencyResolver] 把 30+ 传递依赖落到
 *   `data/luckperms/libs/`，全部追加到 lp-CL 的 URL 集合。
 * - **M6b-2-B-1（当前）**: 把适配器骨架（`top.zoyn.xkbot.permission.luckperms.lp.*`）的
 *   classes/resources 根 URL 挂到 lp-CL；反射创建 `BotLuckPermsBootstrap` 与 `BotLuckPermsPlugin`
 *   实例。**不**调 plugin.load / enable（B-2 才做）。`check / setNode` 仍 UNDEFINED / Unsupported。
 * - **M6b-2-B-2（待办）**: [loadAndEnable] 调 `super.load(); super.enable()` 真正启动 LP。
 * - **M6b-2-B-3（待办）**: [checkPermission] 桥接到 LP `UserManager`。
 *
 * **跨 ClassLoader 边界**: 
 * framework-CL 持有 [bootstrapAny] / [pluginAny] 都是 [Any]，禁止 cast 为
 * `BotLuckPermsBootstrap` / `BotLuckPermsPlugin`（framework-CL 同名副本与 lp-CL 副本是不同 Class）。
 * 所有调用通过反射 + 共享值类型（基本类型 / String / UUID / Map / Path / Logger）穿越。
 */
internal class LuckPermsRuntime private constructor(
    /** lp-CL 加载的 BotLuckPermsBootstrap 实例。framework-CL 必须以 Any 持有。 */
    internal val bootstrapAny: Any,
    /** lp-CL 加载的 BotLuckPermsPlugin 实例。framework-CL 必须以 Any 持有。 */
    internal val pluginAny: Any,
    internal val isolatedClassLoader: LuckPermsIsolatedClassLoader,
    /** LP common.jar + LP api.jar + 全部 transitive dep jar + 自家适配器 root 的 URL 集合。 */
    internal val urls: List<URL>,
) : AutoCloseable {

    /**
     * 在 lp-CL 上下文执行 [block]。把当前线程的 contextClassLoader 临时切到 lp-CL，
     * 给 LP 内部依赖发现（ServiceLoader、`Thread.currentThread().getContextClassLoader()`
     * 等）让出正确视角。M6b-2-B-3 起 `check` 路径会用到。
     */
    fun <T> runOnIsolatedClassLoader(block: (ClassLoader) -> T): T {
        val current = Thread.currentThread()
        val previous = current.contextClassLoader
        return try {
            current.contextClassLoader = isolatedClassLoader
            block(isolatedClassLoader)
        } finally {
            current.contextClassLoader = previous
        }
    }

    override fun close() {
        // 1. 调 plugin.shutdown（B-2 起内部转发 disable）；plugin 持有 bootstrap 引用，先它后 bootstrap
        runCatching {
            val m = pluginAny.javaClass.getMethod("shutdown")
            runOnIsolatedClassLoader { m.invoke(pluginAny) }
        }
        // 2. 调 bootstrap.shutdown（清自家 scheduler / appender）
        runCatching {
            val m = bootstrapAny.javaClass.getMethod("shutdown")
            m.invoke(bootstrapAny)
        }
        // 3. 关闭 lp-CL（释放 URL 上的 jar 文件句柄）
        runCatching { isolatedClassLoader.close() }
    }

    companion object {

        private val runtimeLogger = LoggerFactory.getLogger("LuckPerms.Runtime")
        private val pluginLogger = LoggerFactory.getLogger("LuckPerms.Plugin")

        /** LP common 的 anchor 资源，用于反推 LP common.jar 的 URL。 */
        private const val LP_BOOTSTRAP_RESOURCE: String =
            "me/lucko/luckperms/common/plugin/bootstrap/LuckPermsBootstrap.class"

        private const val LP_BOOTSTRAP_FQN: String =
            "me.lucko.luckperms.common.plugin.bootstrap.LuckPermsBootstrap"

        /** LP API（`net.luckperms:api`）的 anchor 类，用于反推 api jar URL。 */
        private const val LP_API_ANCHOR_RESOURCE: String =
            "net/luckperms/api/LuckPerms.class"

        /** 自家适配器锚点: 放在 lp 子包里的 BotLuckPermsBootstrap 类。 */
        private const val OWN_ADAPTER_ANCHOR_RESOURCE: String =
            "top/zoyn/xkbot/permission/luckperms/lp/BotLuckPermsBootstrap.class"

        /** 自家 config.conf 资源；与适配器同 jar / 同 classes root。 */
        private const val OWN_CONFIG_RESOURCE: String = "config.conf"

        private const val OWN_BOOTSTRAP_FQN: String =
            "top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsBootstrap"

        private const val OWN_PLUGIN_FQN: String =
            "top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsPlugin"

        /**
         * 构造一个 [LuckPermsRuntime]。
         *
         * @throws IllegalStateException 找不到 LP common jar / 自家适配器 root（典型场景: 
         *   framework-CL 上没有 `:permission-luckperms` 提供的 LP 依赖）。
         * @throws java.io.IOException dataDirectory 创建失败（典型场景: 磁盘只读）。
         * @throws Throwable 依赖下载失败（网络不可达 / SHA-256 不匹配）；交由调用方
         *   [LuckPermsPermissionProvider.start] 捕获后退化到 noop 行为。
         */
        fun attach(env: ProviderEnv): LuckPermsRuntime {
            val dataDir = env.dataDirectory.resolve("luckperms").also(::ensureWritableDir)
            val parent = currentClassLoader()

            // 1. LP 自身 + transitive dep
            val urls = mutableListOf<URL>()
            urls += locateJarOrClassesRoot(parent, LP_BOOTSTRAP_RESOURCE)
                ?: error(
                    "找不到 $LP_BOOTSTRAP_RESOURCE 所在 jar；请确认 :permission-luckperms 已正确依赖 LP common（执行 setup-luckperms 脚本）"
                )
            urls += locateJarOrClassesRoot(parent, LP_API_ANCHOR_RESOURCE)
                ?: error(
                    "找不到 $LP_API_ANCHOR_RESOURCE 所在 jar；请确认 framework-CL 上有 net.luckperms:api"
                )

            env.logger.info(
                "正在解析 LuckPerms 传递依赖到 {}（首次启动需要 30-60 秒）...",
                dataDir.resolve("libs"),
            )
            val deps = LuckPermsDependencyResolver(dataDir.resolve("libs")).resolve()
            urls += deps.map { it.path.toUri().toURL() }

            // 2. 自家适配器 root（classes 目录或 jar），让 lp-CL 能 child-first 命中
            //    `top.zoyn.xkbot.permission.luckperms.lp.*`，由 lp-CL 加载这些适配器。
            val ownAdapterRoot = locateJarOrClassesRoot(parent, OWN_ADAPTER_ANCHOR_RESOURCE)
                ?: error(
                    "找不到 $OWN_ADAPTER_ANCHOR_RESOURCE 所在 root；请检查 :permission-luckperms 的 build 输出"
                )
            urls += ownAdapterRoot

            // 自家 config.conf 一般与适配器在同一 root；如果分开（极端测试场景），单独追加
            val ownConfigRoot = locateJarOrClassesRoot(parent, OWN_CONFIG_RESOURCE)
            if (ownConfigRoot != null && ownConfigRoot != ownAdapterRoot) {
                urls += ownConfigRoot
            }

            runtimeLogger.info(
                "LuckPerms 依赖解析完成，共 {} 个 jar/root（含 LP common + LP api + {} 个传递依赖 + 自家适配器 root）",
                urls.size,
                deps.size,
            )

            // 3. 构造 lp-CL；自验 LP 接口可由 child-first 命中
            val isolated = LuckPermsIsolatedClassLoader(urls.toTypedArray(), parent)
            val verifiedLp = isolated.loadClass(LP_BOOTSTRAP_FQN)
            check(verifiedLp.classLoader === isolated) {
                "LuckPermsBootstrap 应由 lp-CL 加载，实际由 ${verifiedLp.classLoader} 提供；" +
                    "可能是 LP common 已经污染 framework-CL，请检查 :permission-luckperms 的 compileOnly 配置"
            }

            // 4. 反射创建 BotLuckPermsBootstrap（lp-CL 副本）
            //    入参全部走"值类型穿越": Path / Logger / String / Function1<URL, Unit>
            val urlSink: (URL) -> Unit = { url -> isolated.addUrl(url) }

            val bootstrapCls = isolated.loadClass(OWN_BOOTSTRAP_FQN)
            check(bootstrapCls.classLoader === isolated) {
                "BotLuckPermsBootstrap 应由 lp-CL 加载，实际由 ${bootstrapCls.classLoader} 提供"
            }
            val bootstrapCtor = bootstrapCls.getDeclaredConstructor(
                Path::class.java,
                org.slf4j.Logger::class.java,
                String::class.java,
                Function1::class.java,
            ).apply { isAccessible = true }
            val frameworkVersion = env.configSnapshot["frameworkVersion"]?.toString() ?: "unknown"
            val bootstrapAny = bootstrapCtor.newInstance(
                dataDir,
                pluginLogger,
                frameworkVersion,
                urlSink,
            )

            // 5. 反射创建 BotLuckPermsPlugin（lp-CL 副本），构造入参是 lp-CL 加载的 bootstrap class
            val pluginCls = isolated.loadClass(OWN_PLUGIN_FQN)
            check(pluginCls.classLoader === isolated) {
                "BotLuckPermsPlugin 应由 lp-CL 加载，实际由 ${pluginCls.classLoader} 提供"
            }
            val pluginCtor = pluginCls.getDeclaredConstructor(bootstrapCls).apply { isAccessible = true }
            val pluginAny = pluginCtor.newInstance(bootstrapAny)

            val runtime = LuckPermsRuntime(bootstrapAny, pluginAny, isolated, urls.toList())

            // 6. 启动 LP plugin（B-2 起真正触发 load + enable）。失败时回滚 lp-CL 与 bootstrap 资源。
            //    必须切到 lp-CL contextClassLoader: LP DependencyManager / TranslationManager
            //    内部用 ServiceLoader 等机制走 Thread.currentThread().getContextClassLoader()，
            //    framework-CL 视角找不到 LP 内部依赖。
            try {
                val loadAndEnable = pluginCls.getMethod("loadAndEnable")
                runtime.runOnIsolatedClassLoader { loadAndEnable.invoke(pluginAny) }
            } catch (t: Throwable) {
                runCatching { runtime.close() }
                throw IllegalStateException("LuckPerms plugin.enable 失败: ${t.cause?.message ?: t.message}", t.cause ?: t)
            }

            return runtime
        }

        private fun ensureWritableDir(path: Path) {
            Files.createDirectories(path)
        }

        private fun currentClassLoader(): ClassLoader =
            Thread.currentThread().contextClassLoader ?: LuckPermsRuntime::class.java.classLoader

        /**
         * 反推某个资源所在的 jar / classes 目录根 URL。
         *
         * - jar 形式: `jar:file:/.../foo.jar!/path/to/Resource.class` → `file:/.../foo.jar`
         * - classes 目录形式（IDE / Gradle test）: 
         *   `file:/.../build/classes/.../path/to/Resource.class` → `file:/.../build/classes/.../`
         */
        private fun locateJarOrClassesRoot(parent: ClassLoader, resourcePath: String): URL? {
            val resource = parent.getResource(resourcePath) ?: return null
            val external = resource.toExternalForm()
            return when {
                external.startsWith("jar:") -> {
                    val jarSection = external.removePrefix("jar:").substringBefore("!")
                    URI(jarSection).toURL()
                }
                external.startsWith("file:") && external.endsWith(resourcePath) -> {
                    URI(external.removeSuffix(resourcePath)).toURL()
                }
                else -> null
            }
        }
    }
}
