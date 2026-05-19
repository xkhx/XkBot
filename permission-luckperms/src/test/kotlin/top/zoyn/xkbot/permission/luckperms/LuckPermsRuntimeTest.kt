package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate
import top.zoyn.xkbot.api.permission.UserSubject
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.coroutines.CoroutineContext

/**
 * 验证 [LuckPermsRuntime] 的三件事：
 * 1. attach 后类加载器拓扑符合预期：LP 接口走 lp-CL，自家 BotLuckPermsBootstrap 走 framework-CL。
 * 2. attach → close → attach 幂等。
 * 3. attach 失败时 [LuckPermsPermissionProvider.start] 不让框架崩溃。
 *
 * 性能：成功路径用共享缓存目录 `build/lp-test-libs/runtime`，避免每个测试 60s 重复下载；
 * 容错路径用 @TempDir，因为它本来就只创建空目录然后触发失败。
 */
class LuckPermsRuntimeTest {

    private fun sharedDataDir(): Path = Paths.get("build", "lp-test-libs", "runtime")
        .toAbsolutePath()
        .also { Files.createDirectories(it) }

    @Test
    fun `attach succeeds and verifies classloader topology`() {
        val env = TestProviderEnv(sharedDataDir())
        val runtime = LuckPermsRuntime.attach(env)
        runtime.use {
            // LP 接口由 lp-CL child-first 命中
            val lpInterface = it.isolatedClassLoader.loadClass(
                "me.lucko.luckperms.common.plugin.bootstrap.LuckPermsBootstrap"
            )
            assertSame(it.isolatedClassLoader, lpInterface.classLoader, "LP 接口应由 lp-CL 加载")

            // 自家适配器（lp 子包）也由 lp-CL child-first 命中：
            // M6b-2-B-1 起 own adapter root 显式挂到 lp-CL URL，且包前缀不在白名单
            val ownBootstrap = it.isolatedClassLoader.loadClass(
                "top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsBootstrap"
            )
            assertSame(it.isolatedClassLoader, ownBootstrap.classLoader, "自家适配器应由 lp-CL 加载")

            // framework-CL 仍能解析同一 FQN 但拿到不同 Class（同名异类，跨 CL 不可 cast）
            val frameworkCopy = env.classLoader.loadClass(
                "top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsBootstrap"
            )
            assertNotSame(ownBootstrap, frameworkCopy, "lp-CL 与 framework-CL 应是不同 Class 副本")
            assertSame(env.classLoader, frameworkCopy.classLoader, "framework-CL 副本应由 framework-CL 加载")
        }
    }

    @Test
    fun `attach close attach is idempotent`() {
        val env = TestProviderEnv(sharedDataDir())
        val first = LuckPermsRuntime.attach(env)
        first.close()
        val second = LuckPermsRuntime.attach(env)
        second.close()
        // 没抛异常即视为通过
        assertTrue(true)
    }

    @Test
    fun `provider start tolerates attach failure`(@TempDir dataDir: Path) = runBlocking {
        // 把 dataDirectory 指向一个已存在的普通文件（非目录），
        // 触发 LuckPermsRuntime.attach 内 ensureWritableDir 抛 FileAlreadyExistsException。
        val sentinel = Files.createFile(dataDir.resolve("not_a_dir"))
        val env = TestProviderEnv(dataDirectory = sentinel)

        val provider = LuckPermsPermissionProvider()
        // start 应捕获并 swallow 异常，不向上抛
        provider.start(env)
        // check 仍是 UNDEFINED
        assertEquals(
            Tristate.UNDEFINED,
            provider.check(UserSubject(1L), "any.node", ContextSet.EMPTY),
        )
        // stop 在没有 runtime 时也不应抛
        provider.stop()
    }

    private class TestProviderEnv(
        override val dataDirectory: Path,
    ) : ProviderEnv {
        override val configSnapshot: Map<String, Any?> = emptyMap()
        override val logger = LoggerFactory.getLogger("LuckPermsRuntimeTest")
        override val coroutineContext: CoroutineContext = Dispatchers.Default
        override val classLoader: ClassLoader = LuckPermsRuntimeTest::class.java.classLoader
    }
}
