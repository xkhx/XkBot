package top.zoyn.xkbot.permission.luckperms

import top.zoyn.xkbot.api.permission.ProviderEnv
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path

/**
 * LuckPerms 运行时编排：把 [BotLuckPermsBootstrap] / [LuckPermsIsolatedClassLoader] /
 * [LuckPermsDependencyResolver] 三者组合起来。
 *
 * 阶段进度：
 * - **M6b-1（已落地）**：lp-CL parent-last + 白名单只挂 LP `common.jar`，自验
 *   `loadClass(LuckPermsBootstrap)` 成功。
 * - **M6b-2-A（当前）**：通过 [LuckPermsDependencyResolver] 调 LP `DependencyManagerImpl`
 *   备用构造器把 30+ 传递依赖下载到 `data/luckperms/libs/`，把 `shouldAutoLoad=true`
 *   的 jar 全部追加到 lp-CL 的 URL 集合。`urls` 字段对外暴露给测试做严格 CL 验证。
 * - **M6b-2-B（待办）**：通过 [runOnIsolatedClassLoader] 在 lp-CL 中反射创建
 *   `BotLuckPermsPlugin extends AbstractLuckPermsPlugin`，触发 LP `plugin.load /
 *   enable`，把 `check / setNode` 接到 LP 内部 API；同时把 LP common 写入
 *   `bootstrap/libs.json` 让生产环境自带。
 */
internal class LuckPermsRuntime private constructor(
    internal val bootstrap: BotLuckPermsBootstrap,
    internal val isolatedClassLoader: LuckPermsIsolatedClassLoader,
    /** LP common.jar + 全部 transitive dep jar 的 URL 集合，便于测试构造严格 CL 验证。 */
    internal val urls: List<URL>,
) : AutoCloseable {

    /**
     * 在 lp-CL 上下文执行 [block]。把当前线程的 contextClassLoader 临时切到 lp-CL，
     * 给 LP 内部依赖发现（ServiceLoader、`Thread.currentThread().getContextClassLoader()`
     * 等）让出正确视角。
     *
     * 当前阶段无调用方；保留接口给 M6b-2-B 使用。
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
        runCatching { isolatedClassLoader.close() }
        bootstrap.shutdown()
    }

    companion object {

        private const val LP_BOOTSTRAP_RESOURCE: String =
            "me/lucko/luckperms/common/plugin/bootstrap/LuckPermsBootstrap.class"

        private const val LP_BOOTSTRAP_FQN: String =
            "me.lucko.luckperms.common.plugin.bootstrap.LuckPermsBootstrap"

        /** LP API（`net.luckperms:api`）的 anchor 类，用于反推 api jar URL。 */
        private const val LP_API_ANCHOR_RESOURCE: String =
            "net/luckperms/api/LuckPerms.class"

        /**
         * 构造一个 [LuckPermsRuntime]。
         *
         * @throws IllegalStateException 找不到 LP common jar（典型场景：framework-CL 上没有
         *   `:permission-luckperms` 提供的 LP 依赖）。
         * @throws java.io.IOException dataDirectory 创建失败（典型场景：磁盘只读）。
         * @throws Throwable 依赖下载失败（网络不可达 / SHA-256 不匹配）；交由调用方
         *   [LuckPermsPermissionProvider.start] 捕获后退化到 noop 行为。
         */
        fun attach(env: ProviderEnv): LuckPermsRuntime {
            val dataDir = env.dataDirectory.resolve("luckperms").also(::ensureWritableDir)
            val bootstrap = BotLuckPermsBootstrap(
                dataDirectory = dataDir,
                slf4jLogger = env.logger,
                version = "0.1.0-stage6b2a",
            )
            val parent = currentClassLoader()

            val urls = mutableListOf<URL>()
            urls += locateJarByResource(parent, LP_BOOTSTRAP_RESOURCE)
                ?: error(
                    "找不到 $LP_BOOTSTRAP_RESOURCE 所在 jar；请确认 :permission-luckperms 已正确依赖 LP common（执行 setup-luckperms 脚本）"
                )
            urls += locateJarByResource(parent, LP_API_ANCHOR_RESOURCE)
                ?: error(
                    "找不到 $LP_API_ANCHOR_RESOURCE 所在 jar；请确认 framework-CL 上有 net.luckperms:api"
                )

            env.logger.info(
                "正在解析 LuckPerms 传递依赖到 {}（首次启动需要 30-60 秒）...",
                dataDir.resolve("libs"),
            )
            val deps = LuckPermsDependencyResolver(dataDir.resolve("libs"), env.logger).resolve()
            urls += deps.map { it.path.toUri().toURL() }
            env.logger.info(
                "LuckPerms 依赖解析完成，共 {} 个 jar（含 LP common + LP api + {} 个传递依赖）",
                urls.size,
                deps.size,
            )

            val isolated = LuckPermsIsolatedClassLoader(urls.toTypedArray(), parent)
            // 轻量自验：LP 接口能从 lp-CL 解析（child-first 命中）。严格自验
            // （loadClass(AbstractLuckPermsPlugin).declaredFields）只在测试中针对
            // platform-CL parent 跑，避免生产路径走全量字段解析的额外开销。
            val verified = isolated.loadClass(LP_BOOTSTRAP_FQN)
            check(verified.classLoader === isolated) {
                "LuckPermsBootstrap 应由 lp-CL 加载，实际由 ${verified.classLoader} 提供；" +
                    "可能是 LP common 已经污染 framework-CL，请检查 :permission-luckperms 的 compileOnly 配置"
            }
            return LuckPermsRuntime(bootstrap, isolated, urls.toList())
        }

        private fun ensureWritableDir(path: Path) {
            Files.createDirectories(path)
        }

        private fun currentClassLoader(): ClassLoader =
            Thread.currentThread().contextClassLoader ?: LuckPermsRuntime::class.java.classLoader

        private fun locateJarByResource(parent: ClassLoader, resourcePath: String): URL? {
            val resource = parent.getResource(resourcePath) ?: return null
            val external = resource.toExternalForm()
            // 典型形式：jar:file:/.../<name>.jar!/<resourcePath>
            if (!external.startsWith("jar:")) return null
            val jarSection = external.removePrefix("jar:").substringBefore("!")
            return URI(jarSection).toURL()
        }
    }
}
