package top.zoyn.xkbot.plugin

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ExecuteResult
import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.config.ConfigSerializer
import top.zoyn.xkbot.api.config.ConfigSource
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
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.scheduler.TaskHandle
import top.zoyn.xkbot.api.storage.KeyValueStore
import top.zoyn.xkbot.api.storage.StorageService
import top.zoyn.xkbot.config.ConfigWatchService
import top.zoyn.xkbot.config.HoconConfigSerializer
import top.zoyn.xkbot.config.HopliteConfigLoader
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import javax.sql.DataSource
import kotlin.reflect.KClass
import kotlin.time.Duration

/**
 * 插件热加载/卸载/重载集成测试。
 *
 * 通过在临时目录中创建包含 xkbot-plugin.json 和插件类的 jar 来模拟真实场景。
 */
class PluginHotLoadTest {

    @TempDir
    lateinit var pluginsDir: Path

    private val supervisor = SupervisorJob()
    private val scope = CoroutineScope(supervisor + Dispatchers.IO)
    private val eventBus = NoopEventBus()
    private val configLoader = HopliteConfigLoader()
    private val configSerializer = HoconConfigSerializer()
    private lateinit var configWatchService: ConfigWatchService
    private val permissionRegistry = TestPermissionRegistry()
    private val commandRegistry = TestCommandRegistry()

    private lateinit var manager: JarPluginManager

    @BeforeEach
    fun setup() {
        configWatchService = ConfigWatchService(scope, eventBus, configLoader, debounceMillis = 50L)
            .also { it.start() }
        manager = JarPluginManager(
            pluginsDirectory = pluginsDir,
            botProvider = { NoopBotClient() },
            eventBus = eventBus,
            commands = commandRegistry,
            permissionService = NoopPermissionService(),
            permissionRegistry = permissionRegistry,
            configLoader = configLoader,
            configSerializer = configSerializer,
            configWatchService = configWatchService,
            storage = NoopStorageService(),
            scheduler = NoopScheduler(),
            services = NoopServiceRegistry(),
        )
    }

    @AfterEach
    fun tearDown() {
        manager.close()
        configWatchService.close()
        scope.cancel()
    }

    @Test
    fun `卸载不存在的插件返回 NotFound`() = runBlocking {
        val result = manager.unloadPlugin("nonexistent")
        assertEquals(PluginUnloadResult.NotFound, result)
    }

    @Test
    fun `加载已存在的插件返回 AlreadyLoaded`() = runBlocking {
        createTestPluginJar("test-plugin", TestPluginA::class.java)
        manager.loadAll()
        manager.enableAll()

        val result = manager.loadPlugin("test-plugin")
        assertEquals(PluginLoadResult.AlreadyLoaded, result)
    }

    @Test
    fun `加载不存在的 jar 返回 NotFound`() = runBlocking {
        val result = manager.loadPlugin("ghost-plugin")
        assertEquals(PluginLoadResult.NotFound, result)
    }

    @Test
    fun `加载缺少依赖的插件返回 MissingDependency`() = runBlocking {
        createTestPluginJar(
            id = "dependent-plugin",
            mainClass = TestPluginA::class.java,
            depends = listOf("base-plugin"),
        )

        val result = manager.loadPlugin("dependent-plugin")
        assertTrue(result is PluginLoadResult.MissingDependency)
        assertEquals(listOf("base-plugin"), (result as PluginLoadResult.MissingDependency).missing)
    }

    @Test
    fun `卸载被硬依赖的插件返回 DependedBy`() = runBlocking {
        createTestPluginJar("base-plugin", TestPluginA::class.java)
        createTestPluginJar(
            id = "dependent-plugin",
            mainClass = TestPluginB::class.java,
            depends = listOf("base-plugin"),
        )
        manager.loadAll()
        manager.enableAll()

        val result = manager.unloadPlugin("base-plugin")
        assertTrue(result is PluginUnloadResult.DependedBy)
        assertEquals(listOf("dependent-plugin"), (result as PluginUnloadResult.DependedBy).dependents)
    }

    @Test
    fun `softDepends 不阻止卸载`() = runBlocking {
        createTestPluginJar("base-plugin", TestPluginA::class.java)
        createTestPluginJar(
            id = "soft-dep-plugin",
            mainClass = TestPluginB::class.java,
            softDepends = listOf("base-plugin"),
        )
        manager.loadAll()
        manager.enableAll()

        val result = manager.unloadPlugin("base-plugin")
        assertEquals(PluginUnloadResult.Success, result)
    }

    @Test
    fun `卸载成功后 loadedDescriptions 不再包含该插件`() = runBlocking {
        createTestPluginJar("test-plugin", TestPluginA::class.java)
        manager.loadAll()
        manager.enableAll()
        assertTrue(manager.loadedDescriptions().any { it.id == "test-plugin" })

        val result = manager.unloadPlugin("test-plugin")
        assertEquals(PluginUnloadResult.Success, result)
        assertTrue(manager.loadedDescriptions().none { it.id == "test-plugin" })
    }

    @Test
    fun `卸载后权限声明被清理`() = runBlocking {
        createTestPluginJar(
            id = "perm-plugin",
            mainClass = TestPluginA::class.java,
            permissions = listOf(PermissionDeclaration("perm.test", "test perm", true)),
        )
        manager.loadAll()
        manager.enableAll()
        assertEquals(true, permissionRegistry.defaultValue("perm.test"))

        manager.unloadPlugin("perm-plugin")
        assertEquals(null, permissionRegistry.defaultValue("perm.test"))
    }

    @Test
    fun `reload 成功`() = runBlocking {
        createTestPluginJar("test-plugin", TestPluginA::class.java)
        manager.loadAll()
        manager.enableAll()

        val result = manager.reloadPlugin("test-plugin")
        assertEquals(PluginReloadResult.Success, result)
        assertTrue(manager.loadedDescriptions().any { it.id == "test-plugin" })
    }

    @Test
    fun `reload 不存在的插件返回 UnloadFailed`() = runBlocking {
        val result = manager.reloadPlugin("ghost")
        assertTrue(result is PluginReloadResult.UnloadFailed)
    }

    @Test
    fun `loadPlugin 成功后 loadedDescriptions 包含新插件`() = runBlocking {
        createTestPluginJar("new-plugin", TestPluginA::class.java)

        val result = manager.loadPlugin("new-plugin")
        assertEquals(PluginLoadResult.Success, result)
        assertTrue(manager.loadedDescriptions().any { it.id == "new-plugin" })
    }

    // ======================== 加载失败记录 / 状态事件 ========================

    @Test
    fun `主类不存在时记录加载失败 修好后成功加载即清除`() = runBlocking {
        createTestPluginJar("gacha", TestPluginA::class.java, mainName = "no.such.Main", fileName = "gacha-1.0.jar")
        val r1 = manager.loadPlugin("gacha")
        assertTrue(r1 is PluginLoadResult.Failed, "r1=$r1")
        val f = manager.loadFailures().single()
        assertEquals("gacha", f.id)
        assertEquals("gacha-1.0.jar", f.file)
        assertTrue(f.reason.contains("no.such.Main"), f.reason)
        assertTrue(f.at > 0)

        createTestPluginJar("gacha", TestPluginA::class.java, fileName = "gacha-1.0.jar")
        assertEquals(PluginLoadResult.Success, manager.loadPlugin("gacha"))
        assertTrue(manager.loadFailures().isEmpty(), "成功加载后应清除失败记录")
        assertEquals("gacha-1.0.jar", manager.loadedFile("gacha"))
    }

    @Test
    fun `启动期 onEnable 失败与缺少描述文件的 jar 都被记录`() = runBlocking {
        createTestPluginJar("boom", TestPluginEnableBoom::class.java)
        JarOutputStream(Files.newOutputStream(pluginsDir.resolve("broken.jar"))).use { jar ->
            jar.putNextEntry(JarEntry("readme.txt"))
            jar.write("no descriptor".toByteArray())
            jar.closeEntry()
        }
        manager.loadAll()
        manager.enableAll()

        val byFile = manager.loadFailures().associateBy { it.file }
        assertEquals(setOf("boom.jar", "broken.jar"), byFile.keys)
        assertTrue(byFile.getValue("boom.jar").reason.contains("enable boom"))
        assertEquals(null, byFile.getValue("broken.jar").id)
        assertTrue(byFile.getValue("broken.jar").reason.contains("xkbot-plugin.json"))
    }

    @Test
    fun `缺少依赖也记录为加载失败`() = runBlocking {
        createTestPluginJar("dep", TestPluginA::class.java, depends = listOf("base"))
        manager.loadPlugin("dep")
        assertTrue(manager.loadFailures().single().reason.contains("base"))
    }

    @Test
    fun `状态监听覆盖加载 卸载 重载`() = runBlocking {
        val events = mutableListOf<String>()
        manager.addStateListener { id, state, version -> events += "$id:${state.wire}:$version" }
        createTestPluginJar("p", TestPluginA::class.java)
        manager.loadPlugin("p")
        manager.reloadPlugin("p")
        manager.unloadPlugin("p")
        assertEquals(
            listOf("p:enabled:1.0.0", "p:reloading:1.0.0", "p:enabled:1.0.0", "p:unloaded:1.0.0"),
            events,
        )

        events.clear()
        createTestPluginJar("bad", TestPluginA::class.java, mainName = "no.such.Main")
        manager.loadPlugin("bad")
        assertEquals(listOf("bad:failed:1.0.0"), events)
    }

    @Test
    fun `jar 句柄被关闭后仍能读出插件描述`() = runBlocking {
        createTestPluginJar("c", TestPluginA::class.java, fileName = "c.jar")
        val jarPath = pluginsDir.resolve("c.jar")

        // 模拟线上：插件被卸载/重载时关掉过这个 jar 的 classloader。
        // 旧实现用 URLClassLoader.getResourceAsStream，会被 JarURLConnection 的
        // 共享 JarFile 缓存污染，之后一律抛 "zip file closed"。
        java.net.URLClassLoader(arrayOf(jarPath.toUri().toURL()), null).close()
        java.net.URLClassLoader(arrayOf(jarPath.toUri().toURL()), null).close()

        val jars = manager.availableJars()
        assertEquals("c", jars.single().description?.id, "关闭过 classloader 后仍应解析出描述")
        assertEquals(emptyList<Any>(), manager.loadFailures().toList())
    }

    @Test
    fun `availableJars 列出未加载的 jar 及其描述`() = runBlocking {
        createTestPluginJar("a", TestPluginA::class.java)
        createTestPluginJar("b", TestPluginB::class.java)
        manager.loadPlugin("a")
        val jars = manager.availableJars()
        assertEquals(listOf("a.jar", "b.jar"), jars.map { it.file })
        assertEquals(listOf(true, false), jars.map { it.loaded })
        assertEquals("b", jars[1].description?.id)
    }

    @Test
    fun `周期任务登记为 task 资源 卸载时随作用域取消`() = runBlocking {
        createTestPluginJar("t", TestPluginWithTask::class.java)
        val r = manager.loadPlugin("t")
        assertEquals(PluginLoadResult.Success, r, "r=$r failures=${manager.loadFailures()}")
        assertEquals(1, manager.resourceCounts("t")["task"])
        manager.unloadPlugin("t")
        assertTrue(manager.resourceCounts("t").isEmpty())
    }

    // ======================== 辅助方法 ========================

    private fun createTestPluginJar(
        id: String,
        mainClass: Class<*>,
        depends: List<String> = emptyList(),
        softDepends: List<String> = emptyList(),
        permissions: List<PermissionDeclaration> = emptyList(),
        mainName: String = mainClass.name,
        fileName: String = "$id.jar",
    ) {
        val description = PluginDescription(
            id = id,
            name = id,
            version = "1.0.0",
            main = mainName,
            depends = depends,
            softDepends = softDepends,
            permissions = permissions,
        )
        val descriptorJson = Json.encodeToString(PluginDescription.serializer(), description)

        val jarPath = pluginsDir.resolve(fileName)
        JarOutputStream(Files.newOutputStream(jarPath)).use { jar ->
            // 写入 xkbot-plugin.json
            jar.putNextEntry(JarEntry("xkbot-plugin.json"))
            jar.write(descriptorJson.toByteArray())
            jar.closeEntry()

            // 写入插件类的 .class 文件
            val classFileName = mainClass.name.replace('.', '/') + ".class"
            val classBytes = mainClass.classLoader.getResourceAsStream(classFileName)?.readBytes()
            if (classBytes != null) {
                jar.putNextEntry(JarEntry(classFileName))
                jar.write(classBytes)
                jar.closeEntry()
            }
            // 同时写入它的内部类（lambda / 协程状态机，如 Main$onEnable$2.class），
            // 否则会从测试 classpath 加载，跨 ClassLoader 访问时抛 IllegalAccessError
            val url = mainClass.classLoader.getResource(classFileName)
            if (url != null && url.protocol == "file") {
                val dir = java.nio.file.Paths.get(url.toURI()).parent
                val prefix = mainClass.simpleName + "$"
                val pkgPath = classFileName.substringBeforeLast('/')
                Files.list(dir).use { files ->
                    files.filter { it.fileName.toString().startsWith(prefix) && it.fileName.toString().endsWith(".class") }
                        .forEach { inner ->
                            jar.putNextEntry(JarEntry("$pkgPath/${inner.fileName}"))
                            jar.write(Files.readAllBytes(inner))
                            jar.closeEntry()
                        }
                }
            }
        }
    }

    // ======================== Mock 实现 ========================

    private class NoopEventBus : EventBus {
        override fun <E : Event> subscribe(
            eventType: Class<E>,
            priority: EventPriority,
            listener: suspend (E) -> Unit,
        ): ListenerRegistration = ListenerRegistration { /* no-op */ }
        override suspend fun publish(event: Event) { /* no-op */ }
    }

    private class TestPermissionRegistry : PermissionRegistry {
        private val map = ConcurrentHashMap<String, PermissionDeclaration>()
        override fun register(permission: PermissionDeclaration) { map[permission.node] = permission }
        override fun unregister(node: String) { map.remove(node) }
        override fun defaultValue(node: String): Boolean? = map[node]?.defaultValue
        override fun all(): List<PermissionDeclaration> = map.values.sortedBy { it.node }
    }

    private class TestCommandRegistry : CommandRegistry {
        private val dispatcher = CommandDispatcher<CommandSource>()
        override fun dispatcher(): CommandDispatcher<CommandSource> = dispatcher
        override fun register(node: LiteralCommandNode<CommandSource>): AutoCloseable {
            dispatcher.root.addChild(node)
            return AutoCloseable { /* no-op for test */ }
        }
        override suspend fun execute(payload: String, source: CommandSource): ExecuteResult =
            ExecuteResult.NotMatched
    }

    private class NoopPermissionService : PermissionService {
        override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = true
        override suspend fun setPermission(subject: PermissionSubject, node: String, value: Boolean, ctx: ContextSet) {}
        override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) {}
    }

    private class NoopBotClient : BotClient {
        override suspend fun sendPrivateMessage(userId: Long, message: Message) = MessageReceipt()
        override suspend fun sendGroupMessage(groupId: Long, message: Message) = MessageReceipt()
    }

    private class NoopStorageService : StorageService {
        override fun dataSource(): DataSource =
            throw UnsupportedOperationException("test")
        override fun pluginDataSource(pluginId: String): DataSource =
            throw UnsupportedOperationException("test")
        override fun database(): org.jetbrains.exposed.v1.jdbc.Database =
            throw UnsupportedOperationException("test")
        override fun kv(): KeyValueStore = object : KeyValueStore {
            override suspend fun get(key: String): ByteArray? = null
            override suspend fun put(key: String, value: ByteArray) {}
            override suspend fun remove(key: String): Boolean = false
            override suspend fun list(prefix: String): List<String> = emptyList()
        }
    }

    private class NoopScheduler : Scheduler {
        override fun schedule(delay: Duration, block: suspend () -> Unit): TaskHandle = NoopTaskHandle
        override fun repeat(initialDelay: Duration, period: Duration, block: suspend () -> Unit): TaskHandle = NoopTaskHandle
        override fun run(block: suspend () -> Unit): TaskHandle = NoopTaskHandle
    }

    private object NoopTaskHandle : TaskHandle {
        override val isActive: Boolean = false
        override fun cancel() {}
    }

    private class NoopServiceRegistry : ServiceRegistry {
        override fun <T : Any> registerService(klass: KClass<T>, service: T): AutoCloseable =
            AutoCloseable {}
        override fun <T : Any> getService(klass: KClass<T>): T? = null
    }
}

// 顶层测试插件类（不能是内部类，否则 jar 中的 class 会引用外部类导致 IncompatibleClassChangeError）
public class TestPluginA : XkBotPlugin() {
    override suspend fun onEnable() {
        logger.info("TestPluginA enabled")
    }
}

public class TestPluginB : XkBotPlugin() {
    override suspend fun onEnable() {
        logger.info("TestPluginB enabled")
    }
}

/** onEnable 必定抛错，用于验证启用失败的记录。 */
public class TestPluginEnableBoom : XkBotPlugin() {
    override suspend fun onEnable() {
        error("enable boom")
    }
}

/** 启用时注册一个周期任务，用于验证 task 资源计数。 */
public class TestPluginWithTask : XkBotPlugin() {
    override suspend fun onEnable() {
        context.scheduler.repeat(Duration.parse("1h"), Duration.parse("1h")) { }
    }
}
