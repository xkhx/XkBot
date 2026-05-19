package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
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
import kotlin.coroutines.CoroutineContext

/**
 * C-1：验证 [LuckPermsPermissionProvider.setNode] 真正写到 LP 存储。
 *
 * 用唯一 QQ 号段 `200_000_xxx` 隔离 H2 残留；测试通过 framework `setPermission` /
 * `unsetPermission` 写入，再用 `check` 读取验证。这同时验证：
 * - LP `target.setNode` 路径走通；
 * - 缓存失效后 check 看到新值；
 * - LP 没有"undefined 值"概念，UNDEFINED 路由到 `unsetNode`。
 */
class LuckPermsPermissionProviderSetNodeTest {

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
    fun `setNode TRUE then check returns TRUE`() = runBlocking {
        val subject = UserSubject(200_000_001L)
        provider.service().setPermission(subject, "xkbot.set.true", true)
        assertEquals(Tristate.TRUE, provider.check(subject, "xkbot.set.true", ContextSet.EMPTY))
    }

    @Test
    fun `setNode FALSE then check returns FALSE`() = runBlocking {
        val subject = UserSubject(200_000_002L)
        provider.service().setPermission(subject, "xkbot.set.false", false)
        assertEquals(Tristate.FALSE, provider.check(subject, "xkbot.set.false", ContextSet.EMPTY))
    }

    @Test
    fun `unsetNode reverts to UNDEFINED`() = runBlocking {
        val subject = UserSubject(200_000_003L)
        provider.service().setPermission(subject, "xkbot.unset.target", true)
        assertEquals(Tristate.TRUE, provider.check(subject, "xkbot.unset.target", ContextSet.EMPTY))

        provider.service().unsetPermission(subject, "xkbot.unset.target")
        assertEquals(Tristate.UNDEFINED, provider.check(subject, "xkbot.unset.target", ContextSet.EMPTY))
    }

    @Test
    fun `unset on missing node does not throw`() = runBlocking {
        val subject = UserSubject(200_000_004L)
        // 节点从未写过
        assertDoesNotThrow {
            runBlocking { provider.service().unsetPermission(subject, "xkbot.never.was") }
        }
        assertEquals(Tristate.UNDEFINED, provider.check(subject, "xkbot.never.was", ContextSet.EMPTY))
    }

    @Test
    fun `setNode TRUE then FALSE flips check result`() = runBlocking {
        val subject = UserSubject(200_000_005L)
        provider.service().setPermission(subject, "xkbot.flip", true)
        assertEquals(Tristate.TRUE, provider.check(subject, "xkbot.flip", ContextSet.EMPTY))

        provider.service().setPermission(subject, "xkbot.flip", false)
        assertEquals(Tristate.FALSE, provider.check(subject, "xkbot.flip", ContextSet.EMPTY))
    }

    @Test
    fun `setNode with context isolates from empty context`() = runBlocking {
        val subject = UserSubject(200_000_006L)
        val groupCtx = ContextSet.EMPTY.with("qq-group", "12345")

        // 在指定群组上下文下设 TRUE
        provider.service().setPermission(subject, "xkbot.ctx.scoped", true, groupCtx)

        // 同 ctx 下：TRUE
        assertEquals(Tristate.TRUE, provider.check(subject, "xkbot.ctx.scoped", groupCtx))
        // 空 ctx 下：UNDEFINED（节点限定 qq-group=12345 才生效）
        assertEquals(Tristate.UNDEFINED, provider.check(subject, "xkbot.ctx.scoped", ContextSet.EMPTY))
        // 其它 group 下：UNDEFINED
        assertEquals(
            Tristate.UNDEFINED,
            provider.check(subject, "xkbot.ctx.scoped", ContextSet.EMPTY.with("qq-group", "99999")),
        )
    }

    /** 暴露 internal `service` 字段。 */
    private fun LuckPermsPermissionProvider.service() =
        // PermissionProvider 接口本身没有 service；这里直接调底层 setNode/check 的封装。
        // 走 framework 高层 service 路径以贴近真实使用。
        TestPermissionService(this)

    /** 把 provider 封装成轻量 service，复用 framework 高层 API 风格。 */
    private class TestPermissionService(private val provider: LuckPermsPermissionProvider) {
        suspend fun setPermission(
            subject: top.zoyn.xkbot.api.permission.PermissionSubject,
            node: String,
            value: Boolean,
            ctx: ContextSet = ContextSet.EMPTY,
        ) {
            provider.setNode(subject, node, Tristate.fromBoolean(value), ctx)
        }

        suspend fun unsetPermission(
            subject: top.zoyn.xkbot.api.permission.PermissionSubject,
            node: String,
            ctx: ContextSet = ContextSet.EMPTY,
        ) {
            provider.setNode(subject, node, Tristate.UNDEFINED, ctx)
        }
    }

    private class TestProviderEnv(
        override val dataDirectory: Path,
    ) : ProviderEnv {
        override val configSnapshot: Map<String, Any?> = emptyMap()
        override val logger = LoggerFactory.getLogger("LuckPermsPermissionProviderSetNodeTest")
        override val coroutineContext: CoroutineContext = Dispatchers.Default
        override val classLoader: ClassLoader = LuckPermsPermissionProviderSetNodeTest::class.java.classLoader
    }
}
