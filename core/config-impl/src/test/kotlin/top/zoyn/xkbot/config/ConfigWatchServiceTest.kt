package top.zoyn.xkbot.config

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import top.zoyn.xkbot.api.config.ConfigReloadEvent
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

class ConfigWatchServiceTest {

    private val supervisor = SupervisorJob()
    private val scope = CoroutineScope(supervisor + Dispatchers.IO)
    private val loader = HopliteConfigLoader()
    private val eventBus = RecordingEventBus()
    private lateinit var watcher: ConfigWatchService

    @AfterEach
    fun tearDown() {
        if (::watcher.isInitialized) watcher.close()
        scope.cancel()
    }

    @Test
    fun `修改文件后通过回调拿到新配置并广播 ConfigReloadEvent`(@TempDir tmp: Path) = runBlocking {
        val file = tmp.resolve("config.conf")
        Files.writeString(file, """value = "v1"""")

        watcher = ConfigWatchService(scope, eventBus, loader, debounceMillis = 50L).also { it.start() }
        val received = AtomicReference<TestConfig?>(null)
        watcher.register(file, TestConfig::class) { received.set(it as TestConfig) }

        // WatchService 在某些 OS / FS 上对刚 register 的目录有冷启动延迟，先等一下再写
        Thread.sleep(200)
        Files.writeString(file, """value = "v2"""")

        val ok = withTimeoutOrNull(15_000L) {
            while (received.get()?.value != "v2") {
                kotlinx.coroutines.delay(50)
            }
            true
        }
        assertEquals(true, ok, "热重载回调超时")
        assertEquals("v2", received.get()?.value)
        // 至少广播一次 ConfigReloadEvent
        assertNotNull(eventBus.events.firstOrNull { it is ConfigReloadEvent })
    }

    @Test
    fun `句柄 close 后修改文件不再触发回调`(@TempDir tmp: Path) = runBlocking {
        val file = tmp.resolve("config.conf")
        Files.writeString(file, """value = "v1"""")

        watcher = ConfigWatchService(scope, eventBus, loader, debounceMillis = 50L).also { it.start() }
        val callCount = java.util.concurrent.atomic.AtomicInteger(0)
        val handle = watcher.register(file, TestConfig::class) { callCount.incrementAndGet() }

        Thread.sleep(200)
        handle.close()

        Files.writeString(file, """value = "v2"""")
        Thread.sleep(800) // 给足时间，确保不会触发
        assertEquals(0, callCount.get())
    }

    data class TestConfig(val value: String = "")

    private class RecordingEventBus : EventBus {
        val events: MutableList<Event> = CopyOnWriteArrayList()
        override fun <E : Event> subscribe(
            eventType: Class<E>,
            priority: EventPriority,
            listener: suspend (E) -> Unit,
        ): ListenerRegistration = ListenerRegistration { /* no-op */ }
        override suspend fun publish(event: Event) {
            events += event
        }
    }
}
