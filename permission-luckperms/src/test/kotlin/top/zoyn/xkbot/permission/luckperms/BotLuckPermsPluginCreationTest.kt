package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ProviderEnv
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.coroutines.CoroutineContext

/**
 * 验证 M6b-2-B-1 的核心目标：在 lp-CL 中能反射创建 [BotLuckPermsBootstrap]
 * （lp 子包副本）+ [BotLuckPermsPlugin]（lp 子包副本）。
 *
 * 关键断言：
 * 1. `bootstrapAny` / `pluginAny` 都由 lp-CL 加载（同名 framework-CL 副本属另一 Class）。
 * 2. 反射调 `pluginAny.getBootstrap()` 返回值就是同一个 `bootstrapAny`（lp-CL 内部一致性）。
 * 3. 反射调 `bootstrapAny.getDataDirectory()` 与 attach 入参一致。
 * 4. 反射调 `bootstrapAny.getServerBrand()` 等于 `xkbot`。
 * 5. **不**触发 `pluginAny.loadAndEnable`（B-1 占位实现什么都不做）。
 */
class BotLuckPermsPluginCreationTest {

    private fun sharedDataDir(): Path = Paths.get("build", "lp-test-libs", "plugin-load")
        .toAbsolutePath()
        .also { Files.createDirectories(it) }

    @Test
    fun `attach reflectively creates bootstrap and plugin under lp-CL`() {
        val env = TestProviderEnv(sharedDataDir())
        LuckPermsRuntime.attach(env).use { runtime ->
            assertSame(
                runtime.isolatedClassLoader,
                runtime.bootstrapAny.javaClass.classLoader,
                "BotLuckPermsBootstrap 实例应由 lp-CL 加载",
            )
            assertSame(
                runtime.isolatedClassLoader,
                runtime.pluginAny.javaClass.classLoader,
                "BotLuckPermsPlugin 实例应由 lp-CL 加载",
            )
            assertEquals(
                "top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsPlugin",
                runtime.pluginAny.javaClass.name,
            )

            // plugin.getBootstrap() 必须返回同一个 bootstrapAny
            val getBootstrap = runtime.pluginAny.javaClass.getMethod("getBootstrap")
            val bs = getBootstrap.invoke(runtime.pluginAny)
            assertSame(runtime.bootstrapAny, bs, "plugin.getBootstrap() 应返回 attach 时构造的 bootstrap")

            // bootstrap.getDataDirectory()
            val getDataDir = runtime.bootstrapAny.javaClass.getMethod("getDataDirectory")
            assertEquals(
                env.dataDirectory.resolve("luckperms").toAbsolutePath().normalize(),
                getDataDir.invoke(runtime.bootstrapAny) as Path,
            )

            // bootstrap.getServerBrand()
            val getServerBrand = runtime.bootstrapAny.javaClass.getMethod("getServerBrand")
            assertEquals("XkBot Console", getServerBrand.invoke(runtime.bootstrapAny) as String)
        }
    }

    @Test
    fun `loadAndEnable triggers LP plugin enable`() {
        val env = TestProviderEnv(sharedDataDir())
        LuckPermsRuntime.attach(env).use { runtime ->
            // attach 内部已经调用了 loadAndEnable；验证 LP plugin 真正进入 running 状态
            val abstractPluginCls = runtime.pluginAny.javaClass.superclass
            val runningField = abstractPluginCls.getDeclaredField("running").apply { isAccessible = true }
            assertEquals(true, runningField.getBoolean(runtime.pluginAny))

            // enable_latch 应该已 countDown
            val getEnableLatch = runtime.bootstrapAny.javaClass.getMethod("getEnableLatch")
            val enableLatch = getEnableLatch.invoke(runtime.bootstrapAny) as java.util.concurrent.CountDownLatch
            assertEquals(0, enableLatch.count)

            // 关键管理器都应非空
            val getStorage = runtime.pluginAny.javaClass.getMethod("getStorage")
            val storage = getStorage.invoke(runtime.pluginAny)
            assertNotNull(storage, "plugin.getStorage() 应在 enable 后返回非空")

            val getConfiguration = runtime.pluginAny.javaClass.getMethod("getConfiguration")
            val configuration = getConfiguration.invoke(runtime.pluginAny)
            assertNotNull(configuration, "plugin.getConfiguration() 应在 enable 后返回非空")
        }
    }

    private class TestProviderEnv(
        override val dataDirectory: Path,
    ) : ProviderEnv {
        override val configSnapshot: Map<String, Any?> = emptyMap()
        override val logger = LoggerFactory.getLogger("BotLuckPermsPluginCreationTest")
        override val coroutineContext: CoroutineContext = Dispatchers.Default
        override val classLoader: ClassLoader = BotLuckPermsPluginCreationTest::class.java.classLoader
    }
}
