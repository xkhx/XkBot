package top.zoyn.xkbot.plugin

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import top.zoyn.xkbot.api.config.Config
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import top.zoyn.xkbot.config.ConfigWatchService
import top.zoyn.xkbot.config.HoconConfigSerializer
import top.zoyn.xkbot.config.HopliteConfigLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference

class ConfigInjectorTest {

    private val supervisor = SupervisorJob()
    private val scope = CoroutineScope(supervisor + Dispatchers.IO)
    private val loader = HopliteConfigLoader()
    private val serializer = HoconConfigSerializer()
    private val eventBus = NoopEventBus()
    private lateinit var watcher: ConfigWatchService

    @AfterEach
    fun tearDown() {
        if (::watcher.isInitialized) watcher.close()
        scope.cancel()
    }

    @Test
    fun `首次注入：写默认配置文件 + 注入字段`(@TempDir tmp: Path) {
        watcher = ConfigWatchService(scope, eventBus, loader, debounceMillis = 50L).also { it.start() }
        val plugin = SamplePlugin()
        val handles = ConfigInjector.inject(
            instance = plugin,
            pluginId = "sample",
            dataDirectory = tmp,
            configLoader = loader,
            configSerializer = serializer,
            watchService = watcher,
        )
        try {
            val configFile = tmp.resolve("config.conf")
            assertTrue(Files.exists(configFile), "应生成默认配置文件")
            val text = Files.readString(configFile)
            assertTrue(text.contains("greeting"), "默认 HOCON 应包含 greeting 字段")
            // 字段应该被初始化为默认实例
            assertEquals("hi", plugin.cfg.greeting)
        } finally {
            handles.forEach { it.close() }
        }
    }

    @Test
    fun `已有配置文件时按文件值注入`(@TempDir tmp: Path) {
        Files.writeString(tmp.resolve("config.conf"), """greeting = "你好"""")

        watcher = ConfigWatchService(scope, eventBus, loader, debounceMillis = 50L).also { it.start() }
        val plugin = SamplePlugin()
        val handles = ConfigInjector.inject(
            instance = plugin,
            pluginId = "sample",
            dataDirectory = tmp,
            configLoader = loader,
            configSerializer = serializer,
            watchService = watcher,
        )
        try {
            assertEquals("你好", plugin.cfg.greeting)
        } finally {
            handles.forEach { it.close() }
        }
    }

    @Test
    fun `修改文件触发热重载并写回字段`(@TempDir tmp: Path) = runBlocking {
        Files.writeString(tmp.resolve("config.conf"), """greeting = "v1"""")

        watcher = ConfigWatchService(scope, eventBus, loader, debounceMillis = 50L).also { it.start() }
        val plugin = SamplePlugin()
        val handles = ConfigInjector.inject(
            instance = plugin,
            pluginId = "sample",
            dataDirectory = tmp,
            configLoader = loader,
            configSerializer = serializer,
            watchService = watcher,
        )
        try {
            assertEquals("v1", plugin.cfg.greeting)
            Thread.sleep(200)
            Files.writeString(tmp.resolve("config.conf"), """greeting = "v2"""")
            val ok = withTimeoutOrNull(15_000L) {
                while (plugin.cfg.greeting != "v2") {
                    kotlinx.coroutines.delay(50)
                }
                true
            }
            assertEquals(true, ok, "字段未在超时内被刷新")
        } finally {
            handles.forEach { it.close() }
        }
    }

    @Test
    fun `key 非空时映射到独立文件`(@TempDir tmp: Path) {
        watcher = ConfigWatchService(scope, eventBus, loader, debounceMillis = 50L).also { it.start() }
        val plugin = MultiKeyPlugin()
        val handles = ConfigInjector.inject(
            instance = plugin,
            pluginId = "multi",
            dataDirectory = tmp,
            configLoader = loader,
            configSerializer = serializer,
            watchService = watcher,
        )
        try {
            assertTrue(Files.exists(tmp.resolve("config.conf")))
            assertTrue(Files.exists(tmp.resolve("alt.conf")))
            assertNotNull(plugin.cfg)
            assertNotNull(plugin.alt)
        } finally {
            handles.forEach { it.close() }
        }
    }

    data class SampleCfg(val greeting: String = "hi")
    data class AltCfg(val flag: Boolean = true)

    private class SamplePlugin : XkBotPlugin() {
        @Config
        lateinit var cfg: SampleCfg
    }

    private class MultiKeyPlugin : XkBotPlugin() {
        @Config
        lateinit var cfg: SampleCfg

        @Config(key = "alt")
        lateinit var alt: AltCfg
    }

    private class NoopEventBus : EventBus {
        override fun <E : Event> subscribe(
            eventType: Class<E>,
            priority: EventPriority,
            listener: suspend (E) -> Unit,
        ): ListenerRegistration = ListenerRegistration { /* no-op */ }
        override suspend fun publish(event: Event) { /* no-op */ }
    }
}
