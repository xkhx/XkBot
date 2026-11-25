package top.zoyn.xkbot.core.runtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.PluginErrorEvent
import top.zoyn.xkbot.api.event.subscribe
import top.zoyn.xkbot.core.bus.SharedFlowEventBus
import java.net.URL
import java.net.URLClassLoader

class PluginAttributionTest {

    private data class FooEvent(override val timestamp: Long = 0) : Event

    /** 构造一个栈顶帧来自 `xkbot-plugin-<id>` ClassLoader 的异常。 */
    private fun pluginThrowable(id: String): Throwable = RuntimeException("boom").apply {
        stackTrace = arrayOf(
            StackTraceElement("xkbot-plugin-$id", null, null, "demo.Main", "onEnable", "Main.kt", 10),
            StackTraceElement("app", null, null, "top.zoyn.Other", "run", "Other.kt", 1),
        )
    }

    @Test
    fun `按 ClassLoader 名称解析插件 id 并排除预扫描加载器`() {
        assertEquals("signin", PluginAttribution.idFromLoaderName("xkbot-plugin-signin"))
        assertNull(PluginAttribution.idFromLoaderName("xkbot-plugin-prescan"))
        assertNull(PluginAttribution.idFromLoaderName("app"))
        assertNull(PluginAttribution.idFromLoaderName(null))

        val parent = URLClassLoader("xkbot-plugin-gacha", arrayOf<URL>(), null)
        val child = URLClassLoader("child", arrayOf<URL>(), parent)
        assertEquals("gacha", PluginAttribution.fromClassLoader(child))
        assertNull(PluginAttribution.fromClassLoader(javaClass.classLoader))
    }

    @Test
    fun `从异常栈 含 cause 找到所属插件`() {
        assertEquals("demo", PluginAttribution.fromThrowable(pluginThrowable("demo")))
        assertEquals("demo", PluginAttribution.fromThrowable(IllegalStateException("wrap", pluginThrowable("demo"))))
        assertNull(PluginAttribution.fromThrowable(RuntimeException("plain")))
    }

    @Test
    fun `事件总线监听器异常按插件归因 拿不到时保留 listener`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val bus = SharedFlowEventBus(scope)
        val ids = mutableListOf<String>()
        val done = CompletableDeferred<Unit>()
        bus.subscribe<PluginErrorEvent> {
            synchronized(ids) { ids += it.pluginId; if (ids.size == 2) done.complete(Unit) }
        }
        val reg = bus.subscribe<FooEvent> { throw pluginThrowable("demo") }
        bus.publish(FooEvent())
        reg.unregister()
        bus.subscribe<FooEvent> { error("plain") }
        bus.publish(FooEvent())
        withTimeout(5_000) { done.await() }
        scope.cancel()
        assertEquals(listOf("demo", "<listener>"), synchronized(ids) { ids.toList() })
    }
}
