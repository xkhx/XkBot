package top.zoyn.xkbot.plugin

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.BotLoginInfo
import top.zoyn.xkbot.api.bot.ForwardNode
import top.zoyn.xkbot.api.bot.GroupInfo
import top.zoyn.xkbot.api.bot.GroupMemberInfo
import top.zoyn.xkbot.api.bot.MessageDetail
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry
import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.config.ConfigSerializer
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.plugin.PluginDescription
import top.zoyn.xkbot.api.plugin.PluginResourceScope
import top.zoyn.xkbot.api.plugin.ServiceRegistry
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.storage.StorageService
import top.zoyn.xkbot.config.ConfigWatchService
import top.zoyn.xkbot.config.HoconConfigStore
import top.zoyn.xkbot.storage.PluginMigrationRunner
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.extension

/**
 * 插件加载器。
 *
 * 阶段语义（对齐 docs/PLAN-revision-001.md §5）: 
 * - [loadAll]: 扫描 `plugins/`，每 jar 一个 [PluginClassLoader]；按 `depends` / `softDepends`
 *   拓扑排序后**逐个完成**: 实例化插件 → 注入 [PluginContext] → 配置注入 → 调 `onLoad()`。
 *   `onLoad` 阶段允许注册服务、自家 schema migration，**不**建议注册命令 / 事件。
 * - [enableAll]: 所有插件已 load 完毕后，按拓扑顺序逐个调 `onEnable()`，
 *   该阶段才推荐 `commands(...)` / `on<E> {}` / 启动协程。
 * - [disableAll]: 反向拓扑顺序逐个调 `onDisable()`，然后框架统一 `resourceScope.closeAll()`，
 *   关闭通过基类 helper / context 注册的命令、事件订阅、服务、配置 reload hook 等。
 *
 * 热加载: 
 * - [loadPlugin]: 运行时加载单个新插件（从 plugins/ 目录扫描）。
 * - [unloadPlugin]: 运行时卸载单个插件（检查硬依赖）。
 * - [reloadPlugin]: 卸载后重新加载同一插件。
 */
public class JarPluginManager(
    private val pluginsDirectory: Path,
    private val botProvider: () -> BotClient,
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
     * 暴露给所有插件的 BotClient 代理：每次方法调用都会现场重新解析当前真实的
     * BotClient。解决"启动早期 Bot 还没连，构造时只能拿到 NoopBotClient，之后
     * Bot 上线插件仍然持有 stale 引用"的问题。
     *
     * 测试场景下 [botProvider] 通常返回固定 stub，行为与之前传入 `bot: BotClient`
     * 一致。生产场景下 [botProvider] 会动态查询当前 [Bot] 列表，自动跟随重连 / 多 Bot。
     */
    private val pluginBot: BotClient = LazyBotClient(botProvider)

    /**
     * 列出当前已加载的插件描述符快照。供控制台命令等只读用途。
     */
    public fun loadedDescriptions(): List<PluginDescription> = synchronized(loaded) {
        loaded.map { it.description }
    }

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
        val snapshot = synchronized(loaded) { loaded.toList() }
        for (entry in snapshot) {
            logger.info("启用插件 {} v{}", entry.description.id, entry.description.version)
            runCatching { entry.instance.onEnable() }
                .onFailure { logger.error("启用插件 {} 失败", entry.description.id, it) }
        }
    }

    public suspend fun disableAll() {
        val snapshot = synchronized(loaded) { loaded.toList().asReversed() }
        for (entry in snapshot) {
            disableOne(entry)
        }
        synchronized(loaded) { loaded.clear() }
    }

    // ======================== 热加载 API ========================

    /**
     * 运行时卸载指定 id 的插件。
     *
     * 如果有其他已加载插件硬依赖（`depends`）该插件，拒绝卸载并返回 [PluginUnloadResult.DependedBy]。
     * softDepends 不阻止卸载，但会打 warn 日志。
     */
    public suspend fun unloadPlugin(id: String): PluginUnloadResult {
        val entry: Loaded
        synchronized(loaded) {
            entry = loaded.find { it.description.id == id }
                ?: return PluginUnloadResult.NotFound

            // 硬依赖检查
            val dependents = loaded
                .filter { it.description.id != id && id in it.description.depends }
                .map { it.description.id }
            if (dependents.isNotEmpty()) {
                return PluginUnloadResult.DependedBy(dependents)
            }

            // softDepends 警告
            val softDependents = loaded
                .filter { it.description.id != id && id in it.description.softDepends }
                .map { it.description.id }
            if (softDependents.isNotEmpty()) {
                logger.warn("插件 {} 被以下插件软依赖，卸载后它们可能受影响: {}", id, softDependents)
            }

            loaded.remove(entry)
        }

        return try {
            disableOne(entry)
            PluginUnloadResult.Success
        } catch (t: Throwable) {
            logger.error("卸载插件 {} 过程中发生异常", id, t)
            PluginUnloadResult.Failed(t)
        }
    }

    /**
     * 运行时加载指定 id 的新插件。
     *
     * 从 [pluginsDirectory] 扫描 jar，找到 `xkbot-plugin.json` 中 id 匹配的那个。
     * 加载后会依次执行 onLoad → onEnable。
     */
    public suspend fun loadPlugin(id: String): PluginLoadResult {
        synchronized(loaded) {
            if (loaded.any { it.description.id == id }) {
                return PluginLoadResult.AlreadyLoaded
            }
        }

        // 扫描 plugins/ 找目标 jar
        val record = scanRecords().find { it.description.id == id }
            ?: return PluginLoadResult.NotFound

        // 依赖检查
        val loadedIds = synchronized(loaded) { loaded.map { it.description.id }.toSet() }
        val missing = record.description.depends.filter { it !in loadedIds }
        if (missing.isNotEmpty()) {
            return PluginLoadResult.MissingDependency(missing)
        }

        return try {
            loadOne(record)
            // 找到刚加载的 entry 并 enable
            val entry = synchronized(loaded) { loaded.find { it.description.id == id } }
            if (entry != null) {
                logger.info("启用插件 {} v{}", entry.description.id, entry.description.version)
                entry.instance.onEnable()
            }
            PluginLoadResult.Success
        } catch (t: Throwable) {
            logger.error("加载插件 {} 失败", id, t)
            // 如果 loadOne 成功但 onEnable 失败，需要清理
            synchronized(loaded) {
                loaded.find { it.description.id == id }?.let { entry ->
                    loaded.remove(entry)
                    runCatching { entry.resourceScope.closeAll() }
                    entry.configCloseables.forEach { c -> runCatching { c.close() } }
                    runCatching { entry.classLoader.close() }
                }
            }
            PluginLoadResult.Failed(t)
        }
    }

    /**
     * 运行时重载指定 id 的插件（卸载 → 重新加载）。
     */
    public suspend fun reloadPlugin(id: String): PluginReloadResult {
        val unloadResult = unloadPlugin(id)
        if (unloadResult != PluginUnloadResult.Success) {
            return PluginReloadResult.UnloadFailed(unloadResult)
        }
        val loadResult = loadPlugin(id)
        if (loadResult != PluginLoadResult.Success) {
            return PluginReloadResult.LoadFailed(loadResult)
        }
        return PluginReloadResult.Success
    }

    // ======================== 内部方法 ========================

    override fun close() {
        // 复用完整卸载流程（onDisable + resourceScope.closeAll + configCloseables + 权限 / 命令注销 +
        // classLoader.close），而不是只 close classLoader——否则残留命令、事件订阅、权限、配置监听，
        // 且 lambda 仍强引用插件实例导致 ClassLoader 泄漏。关停路径用 runBlocking 桥接 suspend。
        runCatching { runBlocking { disableAll() } }
            .onFailure { logger.warn("关闭插件管理器时清理资源失败", it) }
    }

    /**
     * 禁用并清理单个插件的所有资源。
     */
    private suspend fun disableOne(entry: Loaded) {
        logger.info("禁用插件 {}", entry.description.id)
        runCatching { entry.instance.onDisable() }
            .onFailure { logger.warn("禁用插件 {} 失败", entry.description.id, it) }
        // 框架统一回收: 命令、事件订阅、服务、配置 reload hook 等
        runCatching { entry.resourceScope.closeAll() }
            .onFailure { logger.warn("插件 {} 资源回收失败", entry.description.id, it) }
        entry.configCloseables.asReversed().forEach { c -> runCatching { c.close() } }
        // 清理权限声明
        entry.permissionNodes.forEach { node -> permissionRegistry.unregister(node) }
        // 清理命令描述注册表
        entry.commandNames.forEach { name -> CommandDescriptionRegistry.unregister(name) }
        // 持有 ClassLoader 的弱引用，用于泄漏检测
        val classLoaderRef = java.lang.ref.WeakReference(entry.classLoader)
        val pluginId = entry.description.id
        try {
            entry.classLoader.close()
        } catch (_: Throwable) {
            // ignore
        }
        // 异步检测 ClassLoader 是否真的被 GC（泄漏时会出现 lambda/listener 未清理的情况）
        scheduleClassLoaderLeakCheck(pluginId, classLoaderRef)
    }

    /**
     * 调度一次 ClassLoader 泄漏检测：分多轮触发 GC，确认 PluginClassLoader 真的被强引用拖住才告警。
     *
     * 单次 `System.gc()` 在 G1 / ZGC 下不保证回收 Metaspace 中的 ClassLoader；Kotlin 反射
     * （[KClass.memberProperties] / [findAnnotation]）、kotlinx.serialization 的 SerializersCache
     * 等基础设施会在 SoftReference 缓存里短暂持有插件类，等内存压力够大才会清。所以单次 5s 检测
     * 容易误报。
     *
     * 改进策略：
     * - 5 / 10 / 20 秒三轮检测，每轮强制 `System.gc()` + `Runtime.runFinalization()`
     * - 任何一轮观测到 `WeakReference.get() == null` 就视为成功并终止
     * - 三轮都还在才报 warn，文案提示常见成因，引导对照反复 reload 后的 Metaspace 走势
     */
    private fun scheduleClassLoaderLeakCheck(
        pluginId: String,
        ref: java.lang.ref.WeakReference<PluginClassLoader>,
    ) {
        scheduler.schedule(kotlin.time.Duration.parse("5s")) {
            for (round in listOf(0L, 5L, 10L)) {
                if (round > 0) kotlinx.coroutines.delay(round * 1000)
                @Suppress("ExplicitGarbageCollectionCall")
                System.gc()
                @Suppress("DEPRECATION", "removal")
                Runtime.getRuntime().runFinalization()
                kotlinx.coroutines.delay(500)
                if (ref.get() == null) {
                    logger.debug("插件 {} ClassLoader 已被 GC（第 {} 轮）", pluginId, round / 5 + 1)
                    return@schedule
                }
            }
            logger.warn(
                "插件 {} 卸载后 PluginClassLoader 经 3 轮 GC 仍未被回收，可能存在内存泄漏。" +
                    "常见原因：未通过 PluginResourceScope.track 登记的 scheduler 任务 / CoroutineScope；" +
                    "执行中的 HTTP / IO 请求；进程级反射缓存（一般会自行清理，可暂时忽略）。" +
                    "如反复 reload 后 Metaspace 持续增长再深入排查。",
                pluginId,
            )
        }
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
            val descriptorPath = "xkbot-plugin.json"
            val legacyDescriptorPath = "META-INF/xkbot-plugin.json"
            val stream = cl.getResourceAsStream(descriptorPath)
                ?: cl.getResourceAsStream(legacyDescriptorPath)
            stream?.use {
                json.decodeFromString(PluginDescription.serializer(), it.reader().readText())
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
                "插件依赖出现环: ${record.description.id} 路径 ${visiting + record.description.id}"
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

        // 加载过程中分配的资源，失败时需要回滚释放（否则反复 reload 失败会 Metaspace OOM / 残留监听）。
        var registeredPermissionNodes: List<String> = emptyList()
        var configCloseables: List<AutoCloseable> = emptyList()
        var resourceScope: PluginResourceScope? = null
        try {
            // 在 instance 创建之前跑插件 migration，确保 onLoad 看到 schema 已 ready
            migrationRunner.migratePlugin(record.description.id, classLoader)

            val mainClass = classLoader.loadClass(record.description.main)
            val instance = mainClass.getDeclaredConstructor().newInstance()
            require(instance is XkBotPlugin) { "${record.description.main} 必须继承 XkBotPlugin" }

            val permissionNodes = record.description.permissions.map { it.node }
            record.description.permissions.forEach(permissionRegistry::register)
            registeredPermissionNodes = permissionNodes

            val dataDir = pluginsDirectory.resolve(record.description.id).also { it.createDirectories() }
            // logger name 用 `Permission.LuckPerms` / `Plugin.echo` 这种点分前缀，
            // 与 logback `%logger{0}` 取末段的渲染规则配合，控制台显示成 [LuckPerms] / [echo]，
            // 同时 `%logger{1}` 等更长截断也能保留 `Plugin.` 前缀，方便后续过滤。
            val pluginLogger = LoggerFactory.getLogger("Plugin.${record.description.id}")
            val scope = PluginResourceScope(record.description.id, pluginLogger)
            val configStore = HoconConfigStore(
                dataDirectory = dataDir,
                configLoader = configLoader,
                configSerializer = configSerializer,
            )
            resourceScope = scope

            val context = DefaultPluginContext(
                description = record.description,
                dataDirectory = dataDir,
                logger = pluginLogger,
                bot = pluginBot,
                eventBus = eventBus,
                commands = commands,
                permissionService = permissionService,
                permissionRegistry = permissionRegistry,
                configLoader = configLoader,
                configSerializer = configSerializer,
                configStore = configStore,
                storage = storage,
                scheduler = scheduler,
                services = services,
                resourceScope = scope,
            )
            // 1) 注入 context（之后插件内可读 logger / dataDir 等）
            instance.injectContext(context)

            // 2) 注入 @Config 字段并注册热重载监听
            configCloseables = ConfigInjector.inject(
                instance = instance,
                pluginId = record.description.id,
                dataDirectory = dataDir,
                configLoader = configLoader,
                configSerializer = configSerializer,
                watchService = configWatchService,
            )

            // 3) 走 onLoad（让插件准备好被其他插件用）
            instance.onLoad()

            synchronized(loaded) {
                loaded += Loaded(record.description, instance, classLoader, scope, configCloseables, permissionNodes)
            }
            logger.info("已加载插件 {} v{}", record.description.id, record.description.version)
        } catch (t: Throwable) {
            // 回滚已分配资源，避免 classLoader / 监听 / 权限节点泄漏
            configCloseables.asReversed().forEach { c -> runCatching { c.close() } }
            runCatching { resourceScope?.closeAll() }
            registeredPermissionNodes.forEach { node -> runCatching { permissionRegistry.unregister(node) } }
            runCatching { classLoader.close() }
            throw t
        }
    }

    private data class Record(val jar: Path, val description: PluginDescription)

    private data class Loaded(
        val description: PluginDescription,
        val instance: XkBotPlugin,
        val classLoader: PluginClassLoader,
        val resourceScope: PluginResourceScope,
        val configCloseables: List<AutoCloseable>,
        val permissionNodes: List<String>,
    ) {
        /** 该插件注册的顶层命令名（含别名），从 resourceScope 获取。 */
        val commandNames: List<String> get() = resourceScope.commandNames
    }
}

/**
 * 把所有 [BotClient] 调用透传到 [provider] 现取的实例。
 *
 * 用途：让插件持有的 `context.bot` 始终对应当前真实的 [BotClient]。
 * 避免在框架启动早期（OneBot 还没连）固化 NoopBotClient 后，等连上时
 * 仍然走默认实现抛 [UnsupportedOperationException]。
 *
 * 仅做透传，不缓存；多次调用同一方法每次都重解析，开销可忽略。
 *
 * ⚠️ 维护提醒：[BotClient] 接口的所有方法都带 default 实现（throw），所以本类
 * **漏覆盖某个方法也不会编译报错**，只会让该方法绕过透传、直接走默认 throw。
 * 给 [BotClient] 新增方法时，**务必**在这里同步加一条 `override ... = provider().xxx()`。
 */
private class LazyBotClient(private val provider: () -> BotClient) : BotClient {
    override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt =
        provider().sendPrivateMessage(userId, message)

    override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt =
        provider().sendGroupMessage(groupId, message)

    override suspend fun getLoginInfo(): BotLoginInfo = provider().getLoginInfo()

    override suspend fun getGroupMemberInfo(
        groupId: Long,
        userId: Long,
        noCache: Boolean,
    ): GroupMemberInfo? = provider().getGroupMemberInfo(groupId, userId, noCache)

    override suspend fun getGroupMemberList(groupId: Long): List<GroupMemberInfo> =
        provider().getGroupMemberList(groupId)

    override suspend fun getGroupList(): List<GroupInfo> = provider().getGroupList()

    override suspend fun getMessage(messageId: String): MessageDetail? =
        provider().getMessage(messageId)

    override suspend fun deleteMessage(messageId: String): Unit =
        provider().deleteMessage(messageId)

    override suspend fun setGroupBan(groupId: Long, userId: Long, durationSeconds: Long): Unit =
        provider().setGroupBan(groupId, userId, durationSeconds)

    override suspend fun setGroupKick(groupId: Long, userId: Long, rejectAddRequest: Boolean): Unit =
        provider().setGroupKick(groupId, userId, rejectAddRequest)

    override suspend fun setGroupWholeBan(groupId: Long, enable: Boolean): Unit =
        provider().setGroupWholeBan(groupId, enable)

    override suspend fun handleFriendRequest(flag: String, approve: Boolean, remark: String?): Unit =
        provider().handleFriendRequest(flag, approve, remark)

    override suspend fun handleGroupRequest(
        flag: String,
        subType: String,
        approve: Boolean,
        reason: String?,
    ): Unit = provider().handleGroupRequest(flag, subType, approve, reason)

    override suspend fun sendGroupForwardMsg(groupId: Long, nodes: List<ForwardNode>): Unit =
        provider().sendGroupForwardMsg(groupId, nodes)

    override suspend fun sendPrivateForwardMsg(userId: Long, nodes: List<ForwardNode>): Unit =
        provider().sendPrivateForwardMsg(userId, nodes)
}
