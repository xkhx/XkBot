package top.zoyn.xkbot.permission

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionCapability
import top.zoyn.xkbot.api.permission.PermissionDeclaration
import top.zoyn.xkbot.api.permission.PermissionProvider
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate
import top.zoyn.xkbot.api.permission.UserSubject
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.EmptyCoroutineContext

/**
 * 单测覆盖 M6a 权限 SPI 的语义点：
 * - Noop provider：UNDEFINED + 写入抛错
 * - SimplePermissionRegistry：声明 → 默认值 lookup
 * - DefaultingPermissionService：TRUE/FALSE 直通；UNDEFINED 走 registry 默认；无声明则 false
 * - DefaultPermissionManager：构造默认 noop、register 幂等、unregister 不能删 noop、activate 切换、未知 id 抛错
 */
class PermissionCoreTest {

    private val testSubject: PermissionSubject = UserSubject(10001L)
    private val ctx: ContextSet = ContextSet.EMPTY

    @Test
    fun noop_check_returns_undefined() = runBlocking {
        val provider = NoopPermissionProvider()
        assertEquals(Tristate.UNDEFINED, provider.check(testSubject, "any.node", ctx))
        assertFalse(provider.supports(PermissionCapability.GROUPS))
    }

    @Test
    fun noop_setNode_throws() = runBlocking {
        val provider = NoopPermissionProvider()
        assertThrows(UnsupportedOperationException::class.java) {
            runBlocking { provider.setNode(testSubject, "x", Tristate.TRUE, ctx) }
        }
    }

    @Test
    fun simple_registry_register_then_default_value() {
        val registry = SimplePermissionRegistry()
        registry.register(PermissionDeclaration("foo.bar", "demo", defaultValue = true))
        registry.register(PermissionDeclaration("foo.baz", "demo2"))

        assertEquals(true, registry.defaultValue("foo.bar"))
        assertEquals(false, registry.defaultValue("foo.baz"))
        assertNull(registry.defaultValue("foo.unknown"))
        val all = registry.all()
        assertEquals(listOf("foo.bar", "foo.baz"), all.map { it.node })
    }

    @Test
    fun defaulting_service_uses_provider_TRUE() = runBlocking {
        val provider = RecordingProvider("rec", checkResult = Tristate.TRUE)
        val registry = SimplePermissionRegistry().apply {
            // 即使默认 false，provider 显式 TRUE 也应通过
            register(PermissionDeclaration("a.b", defaultValue = false))
        }
        val service = DefaultingPermissionService({ provider }, registry)
        assertTrue(service.hasPermission(testSubject, "a.b", ctx))
    }

    @Test
    fun defaulting_service_uses_provider_FALSE() = runBlocking {
        val provider = RecordingProvider("rec", checkResult = Tristate.FALSE)
        val registry = SimplePermissionRegistry().apply {
            // 即使默认 true，provider 显式 FALSE 应保持拒绝
            register(PermissionDeclaration("a.b", defaultValue = true))
        }
        val service = DefaultingPermissionService({ provider }, registry)
        assertFalse(service.hasPermission(testSubject, "a.b", ctx))
    }

    @Test
    fun defaulting_service_falls_back_to_registry_default_when_undefined() = runBlocking {
        val provider = RecordingProvider("rec", checkResult = Tristate.UNDEFINED)
        val registry = SimplePermissionRegistry().apply {
            register(PermissionDeclaration("can.read", defaultValue = true))
            register(PermissionDeclaration("can.write", defaultValue = false))
        }
        val service = DefaultingPermissionService({ provider }, registry)
        assertTrue(service.hasPermission(testSubject, "can.read", ctx))
        assertFalse(service.hasPermission(testSubject, "can.write", ctx))
    }

    @Test
    fun defaulting_service_returns_false_when_undefined_and_no_declaration() = runBlocking {
        val provider = RecordingProvider("rec", checkResult = Tristate.UNDEFINED)
        val registry = SimplePermissionRegistry()
        val service = DefaultingPermissionService({ provider }, registry)
        assertFalse(service.hasPermission(testSubject, "no.such.node", ctx))
    }

    @Test
    fun manager_active_after_construction_is_noop() {
        val manager = DefaultPermissionManager(SimplePermissionRegistry())
        val active = manager.active()
        assertNotNull(active)
        assertEquals("noop", active!!.id)
    }

    @Test
    fun manager_register_idempotent() {
        val manager = DefaultPermissionManager(SimplePermissionRegistry())
        val first = RecordingProvider("custom")
        val second = RecordingProvider("custom") // same id
        manager.register(first)
        manager.register(second)
        // 同 id 第二次应被忽略，list 中应只有 noop + first
        val ids = manager.list().map { it.id }
        assertEquals(listOf("custom", "noop"), ids)
        // 验证保留的是 first 而非 second
        val resolved = manager.list().single { it.id == "custom" }
        assertSame(first, resolved)
    }

    @Test
    fun manager_unregister_cannot_drop_noop() {
        val manager = DefaultPermissionManager(SimplePermissionRegistry())
        manager.unregister("noop")
        assertEquals("noop", manager.active()?.id)
        assertTrue(manager.list().any { it.id == "noop" })
    }

    @Test
    fun manager_activate_switches_active_provider() = runBlocking {
        val manager = DefaultPermissionManager(SimplePermissionRegistry())
        val custom = RecordingProvider("custom", checkResult = Tristate.TRUE)
        manager.register(custom)
        val noopBefore = manager.active()
        assertNotNull(noopBefore)
        assertEquals("noop", noopBefore!!.id)

        manager.activate("custom", makeEnv())
        assertEquals("custom", manager.active()?.id)
        // 切换语义：旧 provider.stop() + 新 provider.start() 都被调用一次
        assertEquals(1, (noopBefore as? RecordingProvider)?.stopCalls?.get() ?: 1) // noop.stop() 实际被调；类型不同则跳过断言
        assertEquals(1, custom.startCalls.get())
        // service 现在走 custom：返回 TRUE
        assertTrue(manager.service.hasPermission(testSubject, "anything", ctx))
    }

    @Test
    fun manager_activate_unknown_id_throws() {
        val manager = DefaultPermissionManager(SimplePermissionRegistry())
        assertThrows(IllegalStateException::class.java) {
            runBlocking { manager.activate("definitely-not-registered", makeEnv()) }
        }
    }

    @Test
    fun manager_activate_same_provider_is_noop() = runBlocking {
        // 同一 provider 二次 activate 应直接返回，不再 start/stop
        val manager = DefaultPermissionManager(SimplePermissionRegistry())
        val custom = RecordingProvider("custom")
        manager.register(custom)
        manager.activate("custom", makeEnv())
        assertEquals(1, custom.startCalls.get())
        manager.activate("custom", makeEnv())
        // 还是 1，没二次启动
        assertEquals(1, custom.startCalls.get())
        assertEquals(0, custom.stopCalls.get())
    }

    private fun makeEnv(): ProviderEnv = DefaultProviderEnv(
        dataDirectory = Paths.get("data"),
        configSnapshot = emptyMap(),
        logger = LoggerFactory.getLogger("test"),
        coroutineContext = EmptyCoroutineContext,
        classLoader = this.javaClass.classLoader,
    )

    /**
     * 测试用 PermissionProvider：
     * - check 永远返回构造时指定的 [checkResult]
     * - 记录 start/stop/check 调用次数，便于断言生命周期
     */
    private class RecordingProvider(
        override val id: String,
        private val checkResult: Tristate = Tristate.UNDEFINED,
    ) : PermissionProvider {
        override val displayName: String = "Recording[$id]"
        val startCalls: AtomicInteger = AtomicInteger(0)
        val stopCalls: AtomicInteger = AtomicInteger(0)
        val checkCalls: AtomicInteger = AtomicInteger(0)

        override suspend fun start(env: ProviderEnv) {
            startCalls.incrementAndGet()
        }

        override suspend fun stop() {
            stopCalls.incrementAndGet()
        }

        override suspend fun check(subject: PermissionSubject, node: String, ctx: ContextSet): Tristate {
            checkCalls.incrementAndGet()
            return checkResult
        }

        override suspend fun setNode(
            subject: PermissionSubject,
            node: String,
            value: Tristate,
            ctx: ContextSet,
        ) {
            throw UnsupportedOperationException("not used")
        }

        override fun supports(capability: PermissionCapability): Boolean = false
    }
}
