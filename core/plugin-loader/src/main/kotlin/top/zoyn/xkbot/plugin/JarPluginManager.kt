package top.zoyn.xkbot.plugin

import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.config.ConfigSerializer
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.plugin.PluginDescription
import top.zoyn.xkbot.api.plugin.ServiceRegistry
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.storage.StorageService
import top.zoyn.xkbot.config.ConfigWatchService
import top.zoyn.xkbot.storage.PluginMigrationRunner
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.extension

/**
 * 插件加载器。
 *
 * 第一版：扫描 `plugins/`，每个 jar 一个 [PluginClassLoader]，按 `depends` 拓扑排序后
 * 调用 `onLoad → onEnable`；关停时反序 `onDisable` 并关闭 ClassLoader。
 */
public class JarPluginManager(
    private val pluginsDirectory: Path,
    private val bot: BotClient,
    private val eventBus: EventBus,
    private val commands: CommandRegistry,
    private val permissionService: PermissionService,
    private val permissionRegistry: PermissionRegistry,
    private val configLoader: ConfigLoader,
    private val configSerializer: ConfigSerializer,
    private val configWatchService: ConfigWatchService,
    private val storage: StorageService,
    private val scheduler: Scheduler,
    private val services: ServiceRegistry,
    private val migrationRunner: PluginMigrationRunner = PluginMigrationRunner(storage),
) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(JarPluginManager::class.java)
    private val json = Json { ignoreUnknownKeys = true }
    private val loaded = mutableListOf<Loaded>()

    /**
     * 列出当前已加载的插件描述符快照。供控制台命令等只读用途。
     */
    public fun loadedDescriptions(): List<PluginDescription> = loaded.map { it.description }

    public suspend fun loadAll() {
        if (!pluginsDirectory.exists()) {
            pluginsDirectory.createDirectories()
        }
        val records = scanRecords()
        val ordered = topologicalSort(records)
        for (record in ordered) {
            try {
                loadOne(record)
            } catch (t: Throwable) {
                logger.error("加载插件 {} 失败", record.description.id, t)
            }
        }
    }

    public suspend fun enableAll() {
        for (entry in loaded) {
            logger.info("启用插件 {} v{}", entry.description.id, entry.description.version)
            runCatching { entry.instance.onEnable() }
                .onFailure { logger.error("启用插件 {} 失败", entry.description.id, it) }
        }
    }

    public suspend fun disableAll() {
        for (entry in loaded.asReversed()) {
            logger.info("禁用插件 {}", entry.description.id)
            runCatching { entry.instance.onDisable() }
                .onFailure { logger.warn("禁用插件 {} 失败", entry.description.id, it) }
            entry.configCloseables.asReversed().forEach { c -> runCatching { c.close() } }
            try {
                entry.classLoader.close()
            } catch (_: Throwable) {
                // ignore
            }
        }
        loaded.clear()
    }

    override fun close() {
        runCatching { loaded.forEach { it.classLoader.close() } }
        loaded.clear()
    }

    private fun scanRecords(): List<Record> {
        val records = mutableListOf<Record>()
        Files.list(pluginsDirectory).use { paths ->
            paths.filter { it.extension == "jar" }.forEach { jar ->
                val descriptor = readDescriptor(jar) ?: return@forEach
                records += Record(jar, descriptor)
            }
        }
        return records
    }

    private fun readDescriptor(jar: Path): PluginDescription? {
        val cl = PluginClassLoader(
            name = "xkbot-plugin-prescan",
            urls = arrayOf(jar.toUri().toURL()),
            parent = JarPluginManager::class.java.classLoader,
            apiClassLoader = JarPluginManager::class.java.classLoader,
        )
        return try {
            cl.getResourceAsStream("META-INF/xkbot-plugin.json")?.use { stream ->
                json.decodeFromString(PluginDescription.serializer(), stream.reader().readText())
            }
        } catch (t: Throwable) {
            logger.warn("解析插件描述失败: jar={}", jar.fileName, t)
            null
        } finally {
            cl.close()
        }
    }

    private fun topologicalSort(records: List<Record>): List<Record> {
        val byId = records.associateBy { it.description.id }
        val visited = mutableSetOf<String>()
        val visiting = mutableSetOf<String>()
        val ordered = mutableListOf<Record>()

        fun visit(record: Record) {
            if (record.description.id in visited) return
            check(record.description.id !in visiting) {
                "插件依赖出现环：${record.description.id} 路径 ${visiting + record.description.id}"
            }
            visiting += record.description.id
            for (dep in record.description.depends) {
                val target = byId[dep] ?: error("插件 ${record.description.id} 缺少硬依赖 $dep")
                visit(target)
            }
            for (soft in record.description.softDepends) {
                byId[soft]?.let { visit(it) }
            }
            visiting -= record.description.id
            visited += record.description.id
            ordered += record
        }

        records.sortedBy { it.description.loadOrder }.forEach(::visit)
        return ordered
    }

    private suspend fun loadOne(record: Record) {
        val classLoader = PluginClassLoader(
            name = "xkbot-plugin-${record.description.id}",
            urls = arrayOf(record.jar.toUri().toURL()),
            parent = JarPluginManager::class.java.classLoader,
            apiClassLoader = JarPluginManager::class.java.classLoader,
        )

        // 在 instance 创建之前跑插件 migration，确保 onLoad 看到 schema 已 ready
        migrationRunner.migratePlugin(record.description.id, classLoader)

        val mainClass = classLoader.loadClass(record.description.main)
        val instance = mainClass.getDeclaredConstructor().newInstance()
        require(instance is XkBotPlugin) { "${record.description.main} 必须实现 XkBotPlugin" }

        record.description.permissions.forEach(permissionRegistry::register)

        val dataDir = pluginsDirectory.resolve(record.description.id).also { it.createDirectories() }

        // 在 onLoad 之前注入 @Config 字段并注册热重载监听
        val configCloseables = ConfigInjector.inject(
            instance = instance,
            pluginId = record.description.id,
            dataDirectory = dataDir,
            configLoader = configLoader,
            configSerializer = configSerializer,
            watchService = configWatchService,
        )

        val context = DefaultPluginContext(
            description = record.description,
            dataDirectory = dataDir,
            logger = LoggerFactory.getLogger("Plugin.${record.description.id}"),
            bot = bot,
            eventBus = eventBus,
            commands = commands,
            permissionService = permissionService,
            permissionRegistry = permissionRegistry,
            configLoader = configLoader,
            storage = storage,
            scheduler = scheduler,
            services = services,
        )
        instance.onLoad(context)
        loaded += Loaded(record.description, instance, classLoader, configCloseables)
        logger.info("已加载插件 {} v{}", record.description.id, record.description.version)
    }

    private data class Record(val jar: Path, val description: PluginDescription)

    private data class Loaded(
        val description: PluginDescription,
        val instance: XkBotPlugin,
        val classLoader: PluginClassLoader,
        val configCloseables: List<AutoCloseable>,
    )
}
