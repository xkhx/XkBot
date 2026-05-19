package top.zoyn.xkbot.permission.luckperms

import org.slf4j.Logger
import top.zoyn.xkbot.api.permission.ProviderEnv
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path

/**
 * LuckPerms 运行时编排：把 [BotLuckPermsBootstrap] 与 [LuckPermsIsolatedClassLoader] 组合起来。
 *
 * 阶段 6b-1（本类）：
 * - 在 framework-CL 中实例化 [BotLuckPermsBootstrap]（不触发 LP `plugin.load/enable`）。
 * - 反推 framework-CL 中已有的 LP `common.jar` URL，作为 lp-CL 唯一 URL。
 * - 自验：`lpCL.loadClass(LuckPermsBootstrap)` 成功（child-first 命中）。
 * - 失败时抛具名异常，由 [LuckPermsPermissionProvider.start] 捕获并回退到 noop 行为。
 *
 * 阶段 6b-2 起（待办）：
 * - 通过 [runOnIsolatedClassLoader] 在 lp-CL 中反射创建 `BotLuckPermsPlugin`，
 *   触发 LP `plugin.load() / enable()`，把 `check / setNode` 接到 LP 内部 API。
 */
internal class LuckPermsRuntime private constructor(
    internal val bootstrap: BotLuckPermsBootstrap,
    internal val isolatedClassLoader: LuckPermsIsolatedClassLoader,
) : AutoCloseable {

    /**
     * 在 lp-CL 上下文执行 [block]。把当前线程的 contextClassLoader 临时切到 lp-CL，
     * 给 LP 内部依赖发现（ServiceLoader、`Thread.currentThread().getContextClassLoader()`
     * 等）让出正确视角。
     *
     * 阶段 6b-1 暂无调用方；保留接口给 M6b-2 使用，避免那时再改 SPI。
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

        /**
         * 反推 LP common jar 的 URL：通过 [getResource] 找到 `LuckPermsBootstrap.class`，
         * 再从 `jar:file:/.../common-5.5-SNAPSHOT.jar!/...` 形式的 URL 中抽出 jar URL。
         *
         * 当 LP common 不通过 jar 加载（例如开发期 IDE 直接挂源码目录）时返回 null，
         * 此时 lp-CL URL 列表会用一个非 jar URL，后续 `loadClass(LuckPermsBootstrap)`
         * 仍由 parent fallback 解析；但本轮验证依赖于 child-first 命中，会被
         * [attach] 的自验步骤拒绝。
         */
        private const val LP_BOOTSTRAP_RESOURCE: String =
            "me/lucko/luckperms/common/plugin/bootstrap/LuckPermsBootstrap.class"

        private const val LP_BOOTSTRAP_FQN: String =
            "me.lucko.luckperms.common.plugin.bootstrap.LuckPermsBootstrap"

        /**
         * 构造一个 [LuckPermsRuntime]。
         *
         * @throws IllegalStateException 找不到 LP common jar（典型场景：依赖未通过
         *   `setup-luckperms` 脚本发布到 mavenLocal）。
         * @throws java.io.IOException dataDirectory 创建失败（典型场景：磁盘只读）。
         */
        fun attach(env: ProviderEnv): LuckPermsRuntime {
            val dataDir = env.dataDirectory.resolve("luckperms").also(::ensureWritableDir)
            val bootstrap = BotLuckPermsBootstrap(
                dataDirectory = dataDir,
                slf4jLogger = env.logger,
                version = "0.1.0-stage6b1",
            )
            val parent = currentClassLoader()
            val urls = arrayOf(locateLpCommonJar(parent) ?: error("找不到 $LP_BOOTSTRAP_RESOURCE 所在 jar；请确认 :permission-luckperms 已正确依赖 LP common（执行 setup-luckperms 脚本）"))
            val isolated = LuckPermsIsolatedClassLoader(urls, parent)
            // 自验：LP 接口能从 lp-CL 解析（child-first 命中）
            val verified = isolated.loadClass(LP_BOOTSTRAP_FQN)
            check(verified.classLoader === isolated) {
                "LuckPermsBootstrap 应由 lp-CL 加载，实际由 ${verified.classLoader} 提供；" +
                    "可能是 LP common 已经污染 framework-CL，请检查 :permission-luckperms 的 compileOnly 配置"
            }
            return LuckPermsRuntime(bootstrap, isolated)
        }

        private fun ensureWritableDir(path: Path) {
            Files.createDirectories(path)
        }

        private fun currentClassLoader(): ClassLoader =
            Thread.currentThread().contextClassLoader ?: LuckPermsRuntime::class.java.classLoader

        private fun locateLpCommonJar(parent: ClassLoader): URL? {
            val resource = parent.getResource(LP_BOOTSTRAP_RESOURCE) ?: return null
            val external = resource.toExternalForm()
            // 典型形式：jar:file:/.../common-5.5-SNAPSHOT.jar!/me/lucko/...
            if (!external.startsWith("jar:")) return null
            val jarSection = external.removePrefix("jar:").substringBefore("!")
            return URI(jarSection).toURL()
        }
    }
}
