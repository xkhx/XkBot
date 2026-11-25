package top.zoyn.xkbot.app.web

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ExecuteResult
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionDeclaration
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.plugin.PluginDescription
import top.zoyn.xkbot.api.plugin.ServiceRegistry
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.scheduler.TaskHandle
import top.zoyn.xkbot.api.storage.KeyValueStore
import top.zoyn.xkbot.api.storage.StorageService
import top.zoyn.xkbot.api.web.WebRole
import top.zoyn.xkbot.config.ConfigWatchService
import top.zoyn.xkbot.config.HoconConfigSerializer
import top.zoyn.xkbot.config.HopliteConfigLoader
import top.zoyn.xkbot.plugin.JarPluginManager
import top.zoyn.xkbot.plugin.PluginLoadResult
import top.zoyn.xkbot.plugin.PluginReloadResult
import top.zoyn.xkbot.plugin.PluginUnloadResult
import top.zoyn.xkbot.web.event.EventHub
import top.zoyn.xkbot.web.plugin.PluginConfigForms
import java.lang.ref.WeakReference
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CopyOnWriteArrayList
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import javax.sql.DataSource
import kotlin.reflect.KClass
import kotlin.reflect.full.primaryConstructor
import kotlin.time.Duration

/**
 * 真实 [JarPluginManager] + [PluginWebWiring]：插件加载后页面出现、重载后 manifest 恢复且 rev 递增、
 * 卸载后条目消失、`@Config` 绑定可写回、卸载后 PluginClassLoader 被回收且泄漏检测不告警。
 */
class PluginWebWiringTest {

    @TempDir
    lateinit var pluginsDir: Path

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val loader = HopliteConfigLoader()
    private lateinit var watch: ConfigWatchService
    private val scheduled = CopyOnWriteArrayList<suspend () -> Unit>()
    private val logs = ListAppender<ILoggingEvent>()
    private val pmLogger = LoggerFactory.getLogger(JarPluginManager::class.java) as Logger

    @BeforeEach
    fun setUp() {
        watch = ConfigWatchService(scope, NoopEventBus, loader, debounceMillis = 50L).also { it.start() }
        logs.start()
        pmLogger.addAppender(logs)
    }

    @AfterEach
    fun tearDown() {
        pmLogger.detachAppender(logs)
        watch.close()
        scope.cancel()
    }

    private fun manager(wiring: PluginWebWiring) = JarPluginManager(
        pluginsDirectory = pluginsDir,
        botProvider = { NoopBot },
        eventBus = NoopEventBus,
        commands = NoopCommands(),
        permissionService = NoopPermissions,
        permissionRegistry = NoopPermissionRegistry,
        configLoader = loader,
        configSerializer = HoconConfigSerializer(),
        configWatchService = watch,
        storage = NoopStorage,
        scheduler = CapturingScheduler(scheduled),
        services = NoopServices,
        webUiFactory = wiring.webUiFactory,
    ).also { wiring.attachPluginManager(it) }

    /** 按类名从测试 classpath 复制 .class（含 `$` 内部类），不加载这些类。 */
    private fun writePluginJar(id: String, version: String) {
        val desc = PluginDescription(id = id, name = "Web 测试", version = version, main = "top.zoyn.xkbot.app.web.WebTestPlugin")
        val probe = javaClass.classLoader.getResource("top/zoyn/xkbot/app/web/PluginWebWiringTest.class")!!
        val dir = Paths.get(probe.toURI()).parent
        JarOutputStream(Files.newOutputStream(pluginsDir.resolve("$id.jar"))).use { jar ->
            jar.putNextEntry(JarEntry("xkbot-plugin.json"))
            jar.write(Json.encodeToString(PluginDescription.serializer(), desc).toByteArray())
            jar.closeEntry()
            Files.list(dir).use { files ->
                files.filter { it.fileName.toString().startsWith("WebTestPlugin") && it.fileName.toString().endsWith(".class") }
                    .forEach { f ->
                        jar.putNextEntry(JarEntry("top/zoyn/xkbot/app/web/${f.fileName}"))
                        jar.write(Files.readAllBytes(f))
                        jar.closeEntry()
                    }
            }
        }
    }

    @Test
    fun `加载 重载 卸载 manifest 与页面数随生命周期变化`() = runBlocking {
        val hub = EventHub()
        val wiring = PluginWebWiring(hub, enabled = true)
        val pm = manager(wiring)
        writePluginJar("webtest", "1.0.0")

        assertEquals(PluginLoadResult.Success, pm.loadPlugin("webtest"), pm.loadFailures().toString())
        val m1 = wiring.registry.manifest(WebRole.USER, false)
        assertEquals(listOf("dashboard", "logs"), m1.plugins.single().pages.map { it.id })
        assertEquals("mini", m1.plugins.single().widgets.single().id)
        assertEquals(2, wiring.pageCount("webtest"))
        assertEquals(5, pm.resourceCounts("webtest")["web"])
        val rev1 = m1.rev

        assertEquals(PluginReloadResult.Success, pm.reloadPlugin("webtest"))
        val m2 = wiring.registry.manifest(WebRole.USER, false)
        assertEquals(listOf("dashboard", "logs"), m2.plugins.single().pages.map { it.id })
        assertTrue(m2.rev > rev1, "重载后 rev 应递增：$rev1 -> ${m2.rev}")

        assertEquals(PluginUnloadResult.Success, pm.unloadPlugin("webtest"))
        val m3 = wiring.registry.manifest(WebRole.SUPERADMIN, false)
        assertTrue(m3.plugins.isEmpty())
        assertTrue(m3.rev > m2.rev)
        assertNull(wiring.registry.plugin("webtest"))
        assertEquals(0, wiring.pageCount("webtest"))
        pm.close()
    }

    @Test
    fun `配置绑定 描述符打码 写回文件并更新字段`() = runBlocking {
        val wiring = PluginWebWiring(EventHub(), enabled = true)
        val pm = manager(wiring)
        writePluginJar("webtest", "1.0.0")
        assertEquals(PluginLoadResult.Success, pm.loadPlugin("webtest"))

        val file = wiring.configAccess.files("webtest")!!.single()
        assertEquals("config.conf", file.file)
        val dto = PluginConfigForms.describe(file.file, file.type, file.current())
        assertEquals(listOf("greeting", "token"), dto.fields.map { it.key })
        assertEquals("问候语", dto.fields[0].label)
        assertEquals("******", dto.fields[1].value.toString().trim('"'))

        val merged = PluginConfigForms.merge(
            file.type, file.current(),
            mapOf("greeting" to kotlinx.serialization.json.JsonPrimitive("hello"), "token" to kotlinx.serialization.json.JsonPrimitive("******")),
        )
        assertTrue(merged.ok, merged.errors.toString())
        file.save(merged.value!!)
        val text = Files.readString(pluginsDir.resolve("webtest/config.conf"))
        assertTrue(text.contains("hello"), text)
        assertTrue(text.contains("s3cret"), "secret 未被覆盖: $text")
        assertEquals("hello", readGreeting(file.current()!!))
        assertNull(wiring.configAccess.files("ghost"))
        pm.close()
    }

    private fun readGreeting(cfg: Any): Any? =
        cfg::class.java.getMethod("getGreeting").invoke(cfg)

    @Test
    fun `控制台未启用时插件照常加载 门面为 no-op`() = runBlocking {
        val wiring = PluginWebWiring(EventHub(), enabled = false)
        val pm = manager(wiring)
        writePluginJar("webtest", "1.0.0")
        assertEquals(PluginLoadResult.Success, pm.loadPlugin("webtest"))
        assertTrue(wiring.registry.manifest(WebRole.SUPERADMIN, false).plugins.isEmpty())
        assertEquals(0, wiring.pageCount("webtest"))
        pm.close()
    }

    @Test
    fun `卸载后 PluginClassLoader 被回收 泄漏检测不告警`() = runBlocking {
        val wiring = PluginWebWiring(EventHub(), enabled = true)
        val pm = manager(wiring)
        writePluginJar("webtest", "1.0.0")
        assertEquals(PluginLoadResult.Success, pm.loadPlugin("webtest"))
        // 走一遍数据源处理器与配置表单，确保这些路径也不残留引用
        exercise(wiring)
        val ref = classLoaderRef(wiring)
        assertNotNull(ref.get())

        assertEquals(PluginUnloadResult.Success, pm.unloadPlugin("webtest"))
        assertNull(wiring.registry.plugin("webtest"))
        // 运行 JarPluginManager 调度的泄漏检测（本测试的调度器只收集任务，这里同步执行）
        val checks = scheduled.toList()
        scheduled.clear()
        assertTrue(checks.isNotEmpty(), "卸载应调度 ClassLoader 泄漏检测")
        checks.forEach { it() }

        val warnings = logs.list.filter { it.level == Level.WARN && it.formattedMessage.contains("PluginClassLoader") }
        assertTrue(warnings.isEmpty(), "泄漏检测告警: ${warnings.map { it.formattedMessage }}")
        assertNull(ref.get(), "PluginClassLoader 仍被强引用")
        pm.close()
    }

    private suspend fun exercise(wiring: PluginWebWiring) {
        val web = wiring.registry.plugin("webtest")!!
        val handler = web.findDataSource("summary")!!.handler
        val call = object : top.zoyn.xkbot.api.web.WebCall {
            override val account = top.zoyn.xkbot.api.web.WebAccount("admin", WebRole.ADMIN)
            override fun query(name: String): String? = null
            override val queryParameters: Map<String, String> = emptyMap()
            override val bodyText: String = ""
            override fun <T> body(type: kotlin.reflect.KType): T = throw UnsupportedOperationException()
            override fun <T : Any> body(klass: KClass<T>): T = throw UnsupportedOperationException()
        }
        assertEquals(mapOf("greeting" to "hi"), handler(call))
        val file = wiring.configAccess.files("webtest")!!.single()
        PluginConfigForms.describe(file.file, file.type, file.current())
        // 用插件 ClassLoader 里的类构造一个新值（不在测试 ClassLoader 里加载插件类）
        file.type.primaryConstructor!!.callBy(emptyMap())
    }

    private fun classLoaderRef(wiring: PluginWebWiring): WeakReference<ClassLoader> =
        WeakReference(wiring.registry.plugin("webtest")!!.classLoader()!!)

    // ---------------- 测试桩 ----------------

    private class CapturingScheduler(private val sink: MutableList<suspend () -> Unit>) : Scheduler {
        override fun schedule(delay: Duration, block: suspend () -> Unit): TaskHandle { sink += block; return Noop }
        override fun repeat(initialDelay: Duration, period: Duration, block: suspend () -> Unit): TaskHandle = Noop
        override fun run(block: suspend () -> Unit): TaskHandle = Noop
    }

    private object Noop : TaskHandle {
        override val isActive: Boolean = false
        override fun cancel() = Unit
    }

    private object NoopEventBus : EventBus {
        override fun <E : Event> subscribe(eventType: Class<E>, priority: EventPriority, listener: suspend (E) -> Unit) =
            ListenerRegistration { }
        override suspend fun publish(event: Event) = Unit
    }

    private class NoopCommands : CommandRegistry {
        private val d = CommandDispatcher<CommandSource>()
        override fun dispatcher() = d
        override fun register(node: LiteralCommandNode<CommandSource>) = AutoCloseable { }
        override suspend fun execute(payload: String, source: CommandSource) = ExecuteResult.NotMatched
    }

    private object NoopPermissions : PermissionService {
        override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = true
        override suspend fun setPermission(subject: PermissionSubject, node: String, value: Boolean, ctx: ContextSet) = Unit
        override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = Unit
    }

    private object NoopPermissionRegistry : PermissionRegistry {
        override fun register(permission: PermissionDeclaration) = Unit
        override fun defaultValue(node: String): Boolean? = null
        override fun all(): List<PermissionDeclaration> = emptyList()
    }

    private object NoopBot : BotClient {
        override suspend fun sendPrivateMessage(userId: Long, message: Message) = MessageReceipt()
        override suspend fun sendGroupMessage(groupId: Long, message: Message) = MessageReceipt()
    }

    private object NoopStorage : StorageService {
        override fun dataSource(): DataSource = throw UnsupportedOperationException("test")
        override fun pluginDataSource(pluginId: String): DataSource = throw UnsupportedOperationException("test")
        override fun database(): org.jetbrains.exposed.v1.jdbc.Database = throw UnsupportedOperationException("test")
        override fun kv(): KeyValueStore = throw UnsupportedOperationException("test")
    }

    private object NoopServices : ServiceRegistry {
        override fun <T : Any> registerService(klass: KClass<T>, service: T) = AutoCloseable { }
        override fun <T : Any> getService(klass: KClass<T>): T? = null
    }
}
