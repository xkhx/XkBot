package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate
import top.zoyn.xkbot.api.permission.UserSubject
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID
import kotlin.coroutines.CoroutineContext

/**
 * 端到端权限校验：
 * 1. 启动 LuckPermsPermissionProvider；
 * 2. 通过 lp-CL 反射调 `BotLuckPermsPlugin.setPermissionForTest` 写入节点；
 * 3. 调 framework `provider.check(...)`，验证返回 LP 真实结果。
 *
 * 关键设计：
 * - 每个测试用唯一 QQ 号，避免 H2 file 在多次运行间的残留干扰；
 * - 反射调 setPermissionForTest 时**必须**切到 lp-CL contextClassLoader：
 *   LP 内部 `Node.builder(...)` 走 ServiceLoader 寻找 `NodeBuilderRegistry`，需要
 *   能从 lp-CL 看到 LP common 的实现类。
 */
class LuckPermsPermissionProviderCheckTest {

    private fun sharedDataDir(): Path = Paths.get("build", "lp-test-libs", "plugin-load")
        .toAbsolutePath()
        .also { Files.createDirectories(it) }

    private lateinit var provider: LuckPermsPermissionProvider
    private lateinit var env: TestProviderEnv

    @BeforeEach
    fun startProvider() {
        env = TestProviderEnv(sharedDataDir())
        provider = LuckPermsPermissionProvider()
        runBlocking { provider.start(env) }
    }

    @AfterEach
    fun stopProvider() {
        runBlocking { provider.stop() }
    }

    @Test
    fun `check returns TRUE for a granted permission node`() = runBlocking {
        val qq = 100_001L
        setPermission(qq, "xkbot.test.granted", "TRUE")

        val result = provider.check(UserSubject(qq), "xkbot.test.granted", ContextSet.EMPTY)
        assertEquals(Tristate.TRUE, result)
    }

    @Test
    fun `check returns FALSE for an explicitly denied permission node`() = runBlocking {
        val qq = 100_002L
        setPermission(qq, "xkbot.test.denied", "FALSE")

        val result = provider.check(UserSubject(qq), "xkbot.test.denied", ContextSet.EMPTY)
        assertEquals(Tristate.FALSE, result)
    }

    @Test
    fun `check returns UNDEFINED for an unset permission node`() = runBlocking {
        val qq = 100_003L
        // 不写任何节点；不同的 UUID 避免 H2 数据残留
        val result = provider.check(UserSubject(qq), "xkbot.test.unset", ContextSet.EMPTY)
        assertEquals(Tristate.UNDEFINED, result)
    }

    /** 通过 lp-CL 反射给 user 写一个节点。 */
    private fun setPermission(qq: Long, node: String, value: String) {
        val mapper = LuckPermsSubjectMapper()
        val uuid: UUID = mapper.uuidOf(qq)

        val rt = providerRuntime()
        val method = rt.pluginAny.javaClass.getMethod(
            "setPermissionForTest",
            UUID::class.java,
            String::class.java,
            String::class.java,
        )
        rt.runOnIsolatedClassLoader { method.invoke(rt.pluginAny, uuid, node, value) }
    }

    /** 反射拿到 [LuckPermsPermissionProvider] 内部的 runtime（仅测试用）。 */
    private fun providerRuntime(): LuckPermsRuntime {
        val field = LuckPermsPermissionProvider::class.java.getDeclaredField("runtime").apply { isAccessible = true }
        return field.get(provider) as LuckPermsRuntime
    }

    private class TestProviderEnv(
        override val dataDirectory: Path,
    ) : ProviderEnv {
        override val configSnapshot: Map<String, Any?> = emptyMap()
        override val logger = LoggerFactory.getLogger("LuckPermsPermissionProviderCheckTest")
        override val coroutineContext: CoroutineContext = Dispatchers.Default
        override val classLoader: ClassLoader = LuckPermsPermissionProviderCheckTest::class.java.classLoader
    }
}
