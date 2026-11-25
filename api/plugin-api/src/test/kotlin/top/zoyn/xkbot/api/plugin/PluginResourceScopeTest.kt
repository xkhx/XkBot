package top.zoyn.xkbot.api.plugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PluginResourceScopeTest {

    @Test
    fun `track 后 closeAll 反向 LIFO 执行`() {
        val scope = PluginResourceScope("test")
        val order = mutableListOf<Int>()
        scope.track(AutoCloseable { order += 1 })
        scope.track(AutoCloseable { order += 2 })
        scope.track(AutoCloseable { order += 3 })
        assertEquals(3, scope.size())

        scope.closeAll()

        assertEquals(listOf(3, 2, 1), order, "应按 LIFO 顺序关闭")
        assertEquals(0, scope.size(), "closeAll 后内部表清空")
    }

    @Test
    fun `单个 close 抛异常不阻断其它资源关闭`() {
        val scope = PluginResourceScope("test")
        val closed = mutableListOf<String>()
        scope.track(AutoCloseable { closed += "a" })
        scope.track(AutoCloseable { throw RuntimeException("boom") })
        scope.track(AutoCloseable { closed += "c" })

        scope.closeAll()

        // 反向 LIFO：c 先关 OK；b 抛异常被吞；a 仍然关上
        assertEquals(listOf("c", "a"), closed, "异常资源被跳过，其它资源仍关")
    }

    @Test
    fun `closeAll 重复调用安全`() {
        val scope = PluginResourceScope("test")
        var calls = 0
        scope.track(AutoCloseable { calls++ })
        scope.closeAll()
        scope.closeAll() // no-op
        assertEquals(1, calls)
    }

    @Test
    fun `track 返回原对象`() {
        val scope = PluginResourceScope("test")
        val handle = AutoCloseable { /* no-op */ }
        val returned = scope.track(handle)
        assertTrue(handle === returned)
    }

    @Test
    fun `XkBotPlugin 在 injectContext 之前访问 context 抛异常`() {
        val plugin = object : XkBotPlugin() {}
        val ex = assertThrows(IllegalStateException::class.java) { plugin.context }
        assertNotNull(ex.message)
        assertTrue(ex.message!!.contains("PluginContext 尚未注入"), "msg=${ex.message}")
    }

    @Test
    fun `XkBotPlugin 重复 injectContext 抛异常`() {
        val plugin = object : XkBotPlugin() {}
        val ctx = StubPluginContext()
        plugin.injectContext(ctx)
        assertThrows(IllegalStateException::class.java) { plugin.injectContext(ctx) }
    }

    @Test
    fun `trackCommandName 记录命令名并在 closeAll 后清空`() {
        val scope = PluginResourceScope("test")
        scope.trackCommandName("ping")
        scope.trackCommandName("p")
        scope.trackCommandName("echo")

        assertEquals(listOf("ping", "p", "echo"), scope.commandNames)

        scope.closeAll()

        assertEquals(emptyList<String>(), scope.commandNames, "closeAll 后命令名列表应清空")
    }

    @Test
    fun `countsByKind 按 kind 汇总且未指定时归为 other`() {
        val scope = PluginResourceScope("test")
        scope.track(AutoCloseable {}, PluginResourceScope.KIND_COMMAND)
        scope.track(AutoCloseable {}, PluginResourceScope.KIND_COMMAND)
        scope.track(AutoCloseable {}, PluginResourceScope.KIND_LISTENER)
        scope.track(AutoCloseable {})
        scope.track(AutoCloseable {}, "")

        assertEquals(mapOf("command" to 2, "listener" to 1, "other" to 2), scope.countsByKind())

        scope.closeAll()
        assertEquals(emptyMap<String, Int>(), scope.countsByKind(), "closeAll 后计数清空")
    }

    @Test
    fun `DSL helper 登记时带上对应 kind`() = kotlinx.coroutines.runBlocking {
        val plugin = object : XkBotPlugin() {
            override suspend fun onEnable() {
                commands("ping", aliases = listOf("p")) { }
                on<top.zoyn.xkbot.api.event.Event> { }
                registerService(String::class, "svc")
            }
        }
        plugin.injectContext(StubPluginContext())
        plugin.onEnable()
        assertEquals(
            mapOf("command" to 2, "listener" to 1, "service" to 1),
            plugin.resourceScope.countsByKind(),
        )
    }
}
