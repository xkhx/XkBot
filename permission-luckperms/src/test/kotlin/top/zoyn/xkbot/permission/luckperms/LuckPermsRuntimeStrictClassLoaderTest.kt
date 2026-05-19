package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ProviderEnv
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.coroutines.CoroutineContext

/**
 * 严格 ClassLoader 验证：构造一个 parent = [ClassLoader.getPlatformClassLoader] 的
 * `URLClassLoader`，让它**只**能从 lp-CL URL 集合中找到 LP / Adventure / OkHttp 等类。
 *
 * 如果 [LuckPermsDependencyResolver] 漏了某个传递依赖，这里 `loadClass(AbstractLuckPermsPlugin)`
 * 在触发 `getDeclaredFields` 时就会抛 `NoClassDefFoundError`。framework-CL parent 的
 * 宽松路径无法做这一保证。
 *
 * 注意：仅在测试中使用 platform-CL parent。生产路径上 lp-CL 的 parent 仍是 framework-CL，
 * 保留 SLF4J / Kotlin 共享语义。
 */
class LuckPermsRuntimeStrictClassLoaderTest {

    @Test
    fun `resolver output forms a self-contained classloader`() {
        val tmpData = Paths.get("build", "lp-test-libs", "runtime-strict")
            .toAbsolutePath()
            .also { Files.createDirectories(it) }
        val env = TestProviderEnv(dataDirectory = tmpData)

        // 复用 attach 期已下载并落盘的产物，避免单测里再来一次 60s 下载
        LuckPermsRuntime.attach(env).use { runtime ->
            URLClassLoader(runtime.urls.toTypedArray(), ClassLoader.getPlatformClassLoader()).use { strictCL ->
                // LP 接口：URLClassLoader 默认 parent-first，但 platform-CL 看不到 → 自动 fallback 到 child
                val bsInterface = strictCL.loadClass(
                    "me.lucko.luckperms.common.plugin.bootstrap.LuckPermsBootstrap"
                )
                assertSame(strictCL, bsInterface.classLoader, "LuckPermsBootstrap 应由 strictCL 加载")

                // 关键校验：AbstractLuckPermsPlugin 字段引用 Adventure / OkHttp 等类型
                // 只有这些 jar 都被 resolver 解析到 lp-CL URL 中，getDeclaredFields 才不会抛
                val abstractPlugin = strictCL.loadClass(
                    "me.lucko.luckperms.common.plugin.AbstractLuckPermsPlugin"
                )
                val fields = abstractPlugin.declaredFields
                assertTrue(fields.isNotEmpty(), "AbstractLuckPermsPlugin 应有声明字段")
                // 触发字段类型解析；缺类时这里抛 NoClassDefFoundError
                fields.forEach { it.type }
            }
        }
    }

    private class TestProviderEnv(
        override val dataDirectory: Path,
    ) : ProviderEnv {
        override val configSnapshot: Map<String, Any?> = emptyMap()
        override val logger = LoggerFactory.getLogger("LuckPermsRuntimeStrictClassLoaderTest")
        override val coroutineContext: CoroutineContext = Dispatchers.Default
        override val classLoader: ClassLoader = LuckPermsRuntimeStrictClassLoaderTest::class.java.classLoader
    }
}
