package top.zoyn.xkbot.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.cooldown.CooldownEngine
import top.zoyn.xkbot.api.permission.PermissionManager
import top.zoyn.xkbot.command.BrigadierCommandRegistry
import top.zoyn.xkbot.command.CommandStats
import top.zoyn.xkbot.command.MessageDispatcher
import top.zoyn.xkbot.config.ConfigDiffReporter
import top.zoyn.xkbot.config.ConfigWatchService
import top.zoyn.xkbot.config.CooldownOverrideMapper
import top.zoyn.xkbot.config.HoconConfigSerializer
import top.zoyn.xkbot.config.HopliteConfigLoader
import top.zoyn.xkbot.api.event.subscribe
import top.zoyn.xkbot.app.web.toManagedProfile
import top.zoyn.xkbot.app.web.toQqProfile
import top.zoyn.xkbot.api.plugin.registerService
import top.zoyn.xkbot.config.XkBotConfig
import top.zoyn.xkbot.config.loadXkBotConfig
import top.zoyn.xkbot.console.ConsoleBuiltinCommands
import top.zoyn.xkbot.console.ConsoleCommandReader
import top.zoyn.xkbot.console.JLineConsoleReader
import top.zoyn.xkbot.cooldown.CooldownInstaller
import top.zoyn.xkbot.core.runtime.RuntimeContext
import top.zoyn.xkbot.permission.DefaultPermissionManager
import top.zoyn.xkbot.permission.DefaultProviderEnv
import top.zoyn.xkbot.permission.SimplePermissionRegistry
import top.zoyn.xkbot.plugin.JarPluginManager
import top.zoyn.xkbot.plugin.PluginLoadResult
import top.zoyn.xkbot.plugin.PluginReloadResult
import top.zoyn.xkbot.plugin.PluginUnloadResult
import top.zoyn.xkbot.protocol.onebot.OneBotAdapter
import top.zoyn.xkbot.protocol.onebot.SendRateLimitOptions
import top.zoyn.xkbot.storage.HikariStorageService
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 框架最终入口（被 [bootstrap.Main] 反射调用）。
 *
 * 暴露两个 JVM 静态方法: 
 * - [start] 接收 String[] 命令行参数，返回退出码（0 正常）。
 * - [stop] 关停。
 */
public object BootstrapMain {

    /** 框架版本号。日志 / 插件 API 等多处引用。 */
    public const val VERSION: String = "1.4.0"

    private val logger = LoggerFactory.getLogger(BootstrapMain::class.java)
    private val running = AtomicReference<Runtime?>(null)
    private val readyForStop = CompletableDeferred<Unit>()

    /** [start] 完整退出（含 [Runtime.shutdown]）后释放，供 [stop] 等待 main 线程 join。 */
    private val stopComplete = CountDownLatch(1)

    /** 等待 [stop] 完成对应 [Runtime.shutdown] 的最长时间，超时让 JVM 强杀。 */
    private const val STOP_AWAIT_SECONDS: Long = 30L

    @JvmStatic
    public fun start(args: Array<String>): Int {
        // JLine 可用时由 JLine 管终端 ANSI，不需要 Jansi systemInstall
        if (!isJLineAvailable()) {
            installAnsiConsoleIfPresent()
        }
        val configPath = parseConfigPath(args)
        val pluginsDir = parsePluginsDir(args)
        val config = loadXkBotConfig(configPath)
        // 框架升级带来的新配置项不会自动出现在用户已存在的 config.conf 里。
        // 这里做两件事：把内置默认配置完整快照写到 data/reference.conf（diff 用），
        // 并把用户文件里缺失的内置键以 WARN 列出。失败仅记日志，不影响启动。
        runCatching {
            val referenceTarget = configPath.toAbsolutePath().parent
                ?.resolve("data/reference.conf")
                ?: Paths.get("data/reference.conf")
            ConfigDiffReporter.runStartupCheck(configPath, referenceTarget)
        }.onFailure { logger.debug("配置 schema 检查跳过: {}", it.message) }
        logger.info("XkBot {} 启动 配置文件={}", VERSION, configPath)

        return try {
            runBlocking {
                try {
                    val runtime = Runtime(config, configPath, pluginsDir).also { running.set(it) }
                    runtime.start()
                    readyForStop.await()
                    runtime.shutdown()
                    0
                } catch (t: Throwable) {
                    logger.error("XkBot 启动失败", t)
                    1
                }
            }
        } finally {
            stopComplete.countDown()
            if (!isJLineAvailable()) {
                uninstallAnsiConsoleIfPresent()
            }
        }
    }

    @JvmStatic
    public fun stop() {
        if (!readyForStop.isCompleted) readyForStop.complete(Unit)
        // 等 start() 内的 runBlocking 跑完 runtime.shutdown 再返回。
        // 否则 bootstrap 的 shutdown hook 会立刻 close IsolatedClassLoader，
        // main 线程在协程关停过程中再去加载类就会 NoClassDefFoundError。
        try {
            if (!stopComplete.await(STOP_AWAIT_SECONDS, TimeUnit.SECONDS)) {
                logger.warn("等待 XkBot 关停超时（>{}s），强行返回让 JVM 退出", STOP_AWAIT_SECONDS)
            }
        } catch (ie: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun parseConfigPath(args: Array<String>): Path {
        var idx = args.indexOf("--config")
        if (idx >= 0 && idx + 1 < args.size) return Paths.get(args[idx + 1])
        return Paths.get("config.conf")
    }

    private fun parsePluginsDir(args: Array<String>): Path {
        var idx = args.indexOf("--plugins-dir")
        if (idx >= 0 && idx + 1 < args.size) return Paths.get(args[idx + 1])
        return Paths.get("plugins")
    }

    /**
     * 反射安装 Jansi `AnsiConsole.systemInstall()`。
     *
     * 反射是为了让 [libs.jansi] 留作 `runtimeOnly`: 编译期不依赖、测试与库使用方无负担；
     * 运行期 classpath 上有 Jansi 就生效，没有就静默跳过（Win10 1607+ / Linux / macOS 的
     * 终端原生支持 ANSI，logback 的 `%highlight` / `%cyan` 仍然可读，只是旧 cmd 上颜色不
     * 走 Win32 console API 桥）。多次调用会累积安装计数，需要由 [uninstallAnsiConsoleIfPresent]
     * 成对回收。
     */
    private fun installAnsiConsoleIfPresent() {
        try {
            val cls = Class.forName("org.fusesource.jansi.AnsiConsole")
            cls.getMethod("systemInstall").invoke(null)
        } catch (_: ClassNotFoundException) {
            // Jansi 不在 classpath 上: 在已支持 ANSI 的终端上不影响着色，跳过
        } catch (t: Throwable) {
            logger.warn("Jansi systemInstall 失败: {}（不影响其它启动流程）", t.message)
        }
    }

    private fun uninstallAnsiConsoleIfPresent() {
        try {
            val cls = Class.forName("org.fusesource.jansi.AnsiConsole")
            cls.getMethod("systemUninstall").invoke(null)
        } catch (_: ClassNotFoundException) {
            // 同上
        } catch (t: Throwable) {
            logger.warn("Jansi systemUninstall 失败: {}", t.message)
        }
    }

    /** 检测 JLine3 是否在 classpath 上。 */
    private fun isJLineAvailable(): Boolean = try {
        Class.forName("org.jline.reader.LineReader")
        true
    } catch (_: ClassNotFoundException) {
        false
    }

    /** 单次运行实例。 */
    private class Runtime(
        private val config: XkBotConfig,
        private val configPath: Path,
        private val pluginsDir: Path,
    ) : AutoCloseable {

        private val context = RuntimeContext()
        private val storage = HikariStorageService(config.database)
        private val permissionRegistry = SimplePermissionRegistry()
        private val permissionManager: DefaultPermissionManager = DefaultPermissionManager(permissionRegistry)

        /**
         * 命令审计的延迟引用：`AuditLogService` 在 webConsole 启用流程里才构造，命令审计 sink
         * 通过 supplier 拿这里的引用。重启 / 关闭 webConsole 时回收为 null。
         */
        private val auditLogServiceRef = java.util.concurrent.atomic.AtomicReference<top.zoyn.xkbot.web.service.AuditLogService>()

        /**
         * Web 控制台统一事件通道（`/ws/events`）。始终构造（开销只是一个 SharedFlow），
         * 让 OneBot 适配器等在 webConsole 启用前就能拿到引用；无订阅者时事件直接丢弃。
         * 后续任务的插件状态 / 申请存储 / WebUiRegistry 也从这里发布。
         */
        private val eventHub = top.zoyn.xkbot.web.event.EventHub()

        /**
         * Web 控制台 P4：插件页面注册表 + 插件门面工厂 + `@Config` 访问。须在插件加载前构造
         * （插件 onEnable 时注册页面）；Web 控制台未启用时门面为 no-op。
         */
        private val pluginWeb = top.zoyn.xkbot.app.web.PluginWebWiring(
            eventHub = eventHub,
            enabled = config.webConsole.enabled,
        )

        /**
         * Web 控制台 P3 组装：总览数据、消息计数、申请存储、插件状态事件。始终构造，
         * 让申请 / 计数在 Web 控制台启用前就开始收集（见 [top.zoyn.xkbot.app.web.OverviewWiring]）。
         */
        private val overviewWiring = top.zoyn.xkbot.app.web.OverviewWiring(
            eventHub = eventHub,
            scope = context.scope,
            scheduler = context.scheduler,
            bots = context.bots,
        )

        init {
            // PluginDto.pages 取插件已注册的 Web 页面数
            overviewWiring.pageCounter = pluginWeb::pageCount
        }

        /**
         * 命令菜单图片渲染器。构造失败（缺字体环境异常 / image-render 依赖未就位等）时为 null，
         * `/help` 自动走纯文字。即便 `help.render=text` 也会尝试创建，以支持运行时热切到 image。
         */
        private val menuRenderer: top.zoyn.xkbot.api.command.MenuRenderer? = runCatching {
            val outputDir = configPath.toAbsolutePath().parent?.resolve("data/rendered-menu")
                ?: Paths.get("data/rendered-menu")
            val imageRenderer = top.zoyn.xkbot.image.ImageRenderer(outputDir)
            top.zoyn.xkbot.image.TavoloMenuRenderer(imageRenderer, subtitle = "前缀 ${config.command.prefixes.joinToString(" / ")}")
        }.onFailure {
            LoggerFactory.getLogger(Runtime::class.java).warn("命令菜单图片渲染器初始化失败，/help 将使用纯文字: {}", it.message)
        }.getOrNull()

        private val commandRegistry = BrigadierCommandRegistry(
            eventBus = context.eventBus,
            auditSinkProvider = {
                val service = auditLogServiceRef.get() ?: return@BrigadierCommandRegistry null
                top.zoyn.xkbot.api.command.audit.CommandAuditSink { source, type, target, ok, message ->
                    // actor：Web 执行的命令在请求协程里，AuditActor 已带上 Web 用户名；
                    // 控制台 stdin / JLine 没有上下文，按 "console" 记；QQ 来源保持 null
                    val actor = top.zoyn.xkbot.web.service.AuditActor.current()
                        ?: if (source == "console") top.zoyn.xkbot.web.service.AuditActor.CONSOLE else null
                    service.record(source = source, type = type, target = target, ok = ok, message = message, actor = actor)
                }
            },
            menuRenderer = menuRenderer,
            useImageMenu = { config.help.render.equals("image", ignoreCase = true) },
        )
        private val configLoader = HopliteConfigLoader()
        private val configSerializer = HoconConfigSerializer()
        private var configWatchService: ConfigWatchService? = null
        private var oneBotAdapter: OneBotAdapter? = null
        /** QQ 官方 Bot 适配器；启动后始终存在。 */
        private var qqBotAdapter: top.zoyn.xkbot.protocol.qqbot.QqBotAdapter? = null
        /** openid ↔ 数字 ID 映射；`/qqid` 命令使用。 */
        private var qqIdMapper: top.zoyn.xkbot.protocol.qqbot.QqIdMapper? = null
        private var qqCommandHandle: AutoCloseable? = null
        /** 聊天记录运行时；启动后始终存在（禁用时内部为 noop 服务）。 */
        private val historyRuntimeRef =
            java.util.concurrent.atomic.AtomicReference<top.zoyn.xkbot.history.HistoryRuntime>()
        private var pluginManager: JarPluginManager? = null
        private var messageDispatcher: MessageDispatcher? = null
        private var consoleReader: ConsoleCommandReader? = null
        private var jlineReader: JLineConsoleReader? = null
        private var pluginCommandHandle: AutoCloseable? = null
        private var statusCommandHandle: AutoCloseable? = null
        private var permCommandHandle: AutoCloseable? = null
        private var webCommandHandle: AutoCloseable? = null
        private var webConsoleServer: top.zoyn.xkbot.web.WebConsoleServer? = null
        /** Web 控制台 IP 白名单存储；webConsole 启用时构造，供 /web 命令操作。 */
        private var ipAllowStore: top.zoyn.xkbot.web.auth.IpAllowStore? = null
        /** 部署安全统计（明文访问、缺真实 IP 头）；webConsole 启用时构造，供总览检查规则读取。 */
        private var webConsoleDeploymentStats: top.zoyn.xkbot.web.service.DeploymentStats? = null
        private val startTime = System.currentTimeMillis()

        suspend fun start() {
            // 1. 创建数据目录
            Files.createDirectories(Paths.get("data"))
            Files.createDirectories(pluginsDir)

            // 2. 数据库迁移
            withContext(Dispatchers.IO) { storage.migrate() }

            // 2.5 冷却系统: 把 KV 持久化能力装到 CooldownFactory，并注入 HOCON 覆盖表
            CooldownInstaller.attach(storage, context.scope)
            val cooldownOverrides = CooldownOverrideMapper.toRuntimeAll(config.cooldowns)
            CooldownEngine.applyOverrides(cooldownOverrides)
            if (cooldownOverrides.isNotEmpty()) {
                logger.info("已加载 {} 条 xkbot.cooldowns 覆盖: {}", cooldownOverrides.size, cooldownOverrides.keys)
            }

            // 2.6 命令统计: 注入 KV 持久化并加载历史数据
            CommandStats.init(KvCommandStatsPersistence(storage.kv()))
            // 每 5 分钟刷盘一次
            context.scheduler.repeat(
                initialDelay = kotlin.time.Duration.parse("5m"),
                period = kotlin.time.Duration.parse("5m"),
            ) { CommandStats.flush() }

            // 2.65 聊天记录：先于协议启动，保证第一条消息就能入队
            // 官方 Bot 的覆盖范围要问平台侧的群接收设置（recv_msg_setting），
            // 但 QQ 适配器在协议启动阶段才建好，所以先留一个占位解析器。
            var qqCoverageOf: (suspend (top.zoyn.xkbot.api.history.ConversationKey) -> top.zoyn.xkbot.api.history.CoverageKind)? = null
            val historyRuntime = top.zoyn.xkbot.history.HistoryRuntime(
                dataSource = storage.dataSource(),
                settings = config.history.toHistorySettings(),
                scope = context.scope,
                driver = config.database.driver,
                coverageProvider = { scope ->
                    when (scope.platform) {
                        // OneBot 普通群消息能看到全部内容
                        "onebot11" -> top.zoyn.xkbot.api.history.CoverageKind.FULL
                        else -> qqCoverageOf?.invoke(scope) ?: top.zoyn.xkbot.api.history.CoverageKind.UNKNOWN
                    }
                },
            )
            historyRuntime.start()
            historyRuntimeRef.set(historyRuntime)
            historyRuntime.recorder?.let { recorder ->
                context.eventBus.subscribe<top.zoyn.xkbot.api.event.GroupMessageEvent>(
                    top.zoyn.xkbot.api.event.EventPriority.HIGHEST,
                ) { recorder.onGroupMessage(it) }
                context.eventBus.subscribe<top.zoyn.xkbot.api.event.GroupMessageRecallEvent>(
                    top.zoyn.xkbot.api.event.EventPriority.HIGHEST,
                ) { recorder.onGroupRecall(it) }
            }

            // 2.7 QQ 官方 Bot: openid → 数字 ID 映射（复用既有数据源，重启后映射稳定）
            val qqIdStore = top.zoyn.xkbot.storage.ExposedQqIdStore.create(storage.dataSource())
            val qqIdMapper = top.zoyn.xkbot.protocol.qqbot.QqIdMapper(qqIdStore)
            this.qqIdMapper = qqIdMapper
            context.services.registerService<top.zoyn.xkbot.api.qqbot.QqOfficialIds>(qqIdMapper)

            // 3. 权限: 注册内置 xkperm + ServiceLoader 发现 + 激活
            permissionManager.register(
                top.zoyn.xkbot.permission.xkperm.XkPermProvider(storage.dataSource()),
            )
            permissionManager.discoverFromServiceLoader(this.javaClass.classLoader)
            val configuredProviderId = config.permission.provider
            // LuckPerms 已移除：老配置写 luckperms 时按 xkperm 处理，并提示改配置
            val providerId = if (configuredProviderId.equals("luckperms", ignoreCase = true)) {
                logger.warn(
                    "LuckPerms 已移除，permission.provider={} 按 xkperm 处理；请把配置改成 provider = \"xkperm\"",
                    configuredProviderId,
                )
                "xkperm"
            } else {
                configuredProviderId
            }
            if (providerId == "noop") {
                logger.warn(
                    "权限提供者为 noop: 所有需要权限的命令仅依据声明的默认值生效，" +
                        "且无法 setPermission；生产环境请把 permission.provider 切换到 xkperm",
                )
            }
            try {
                // 提前从注册中心查 provider 实例，拿到正确的 logTag（xkperm -> "XkPerm"，
                // 兜底是 id 首字母大写）。activate 之前 logger 已创建，符合"启动期日志格式
                // 一开始就稳定"的预期。
                val providerLogTag = permissionManager.list().firstOrNull { it.id == providerId }?.logTag
                    ?: providerId.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                val env = DefaultProviderEnv(
                    dataDirectory = Paths.get("data"),
                    configSnapshot = mapOf(
                        "superusers" to config.permission.superusers,
                        "frameworkVersion" to VERSION,
                    ),
                    logger = LoggerFactory.getLogger("Permission.$providerLogTag"),
                    coroutineContext = context.scope.coroutineContext,
                    classLoader = this.javaClass.classLoader,
                    eventBus = context.eventBus,
                )
                permissionManager.activate(providerId, env)
            } catch (t: Throwable) {
                logger.error(
                    "激活权限提供者 {} 失败: {}；回退到 noop",
                    providerId,
                    t.message,
                )
                val env = DefaultProviderEnv(
                    dataDirectory = Paths.get("data"),
                    configSnapshot = emptyMap(),
                    logger = LoggerFactory.getLogger("Permission.Noop"),
                    coroutineContext = context.scope.coroutineContext,
                    classLoader = this.javaClass.classLoader,
                    eventBus = context.eventBus,
                )
                permissionManager.activate("noop", env)
            }

            // 3.5 权限管理命令 /perm 在步骤 7 与控制台命令一起注册

            // 4. 命令系统: 监听消息事件
            messageDispatcher = MessageDispatcher(
                eventBus = context.eventBus,
                commands = commandRegistry,
                permissionService = permissionManager.service,
                prefixes = config.command.prefixes,
                insufficientMessage = config.permission.insufficientMessage,
            ).also { it.start() }

            // 4.5 总览 / 申请：订阅消息计数、插件异常、好友 / 加群申请（须早于协议层连接）
            overviewWiring.start(context.eventBus)
            overviewWiring.attachAdapter { oneBotAdapter }

            // 5. 协议层: 从持久化连接配置启动正向 WS / 反向 WS；适配器始终存在，供控制台运行期增删
            val onebot = config.protocol.onebot
            val rateLimit = SendRateLimitOptions(
                enabled = onebot.sendRateLimit.enabled,
                perSecond = onebot.sendRateLimit.perSecond,
                burst = onebot.sendRateLimit.burst,
            )
            val profileStore = top.zoyn.xkbot.app.web.BotProfileStore(
                file = configPath.toAbsolutePath().parent
                    ?.resolve("data/bot-profiles.json")
                    ?: Paths.get("data/bot-profiles.json"),
                seedConfig = config,
            )
            val adapter = OneBotAdapter(
                eventBus = context.eventBus,
                parentScope = context.scope,
                botRegistry = context.bots,
                onPresenceChanged = { selfId, connected, label ->
                    eventHub.publish(
                        "bot.state",
                        top.zoyn.xkbot.web.event.BotStateEvent(selfId = selfId, connected = connected, sessionLabel = label),
                    )
                    overviewWiring.onPresenceChanged(selfId, connected, label)
                },
                sendObserver = overviewWiring.sendObserver,
                managedRateLimit = rateLimit,
                messageObserver = top.zoyn.xkbot.api.bot.MessageSendObserver { sent ->
                    historyRuntimeRef.get()?.recorder?.onSent(sent)
                },
            )
            for (record in profileStore.load()) {
                runCatching { adapter.addManagedProfile(record.toManagedProfile()) }
                    .onFailure { logger.warn("跳过无效的连接配置 {}: {}", record.id, it.message) }
            }
            adapter.start()
            oneBotAdapter = adapter

            // 5.5 QQ 官方 Bot: 与 OneBot 并行的第二条协议通道
            val qqAdapter = top.zoyn.xkbot.protocol.qqbot.QqBotAdapter(
                eventBus = context.eventBus,
                parentScope = context.scope,
                botRegistry = context.bots,
                mapper = qqIdMapper,
                onPresenceChanged = { selfId, connected, label ->
                    eventHub.publish(
                        "bot.state",
                        top.zoyn.xkbot.web.event.BotStateEvent(selfId = selfId, connected = connected, sessionLabel = label),
                    )
                    overviewWiring.onPresenceChanged(selfId, connected, label)
                },
                messageObserver = top.zoyn.xkbot.api.bot.MessageSendObserver { sent ->
                    historyRuntimeRef.get()?.recorder?.onSent(sent)
                },
            )
            for (record in profileStore.load().filter { it.type == "qq-official" }) {
                runCatching { qqAdapter.addProfile(record.toQqProfile()) }
                    .onFailure { logger.warn("跳过无效的 QQ 官方 Bot 配置 {}: {}", record.id, it.message) }
            }
            qqAdapter.start()
            qqBotAdapter = qqAdapter
            val qqGroupAdmin = top.zoyn.xkbot.protocol.qqbot.QqGroupAdminImpl(qqAdapter, qqIdMapper)
            context.services.registerService<top.zoyn.xkbot.api.qqbot.QqGroupAdmin>(qqGroupAdmin)
            // 官方 Bot 覆盖范围：以平台侧 bot_state.recv_msg_setting 为准，
            // 不靠"收到过非 @ 消息"推断；查不到就老实标 UNKNOWN，不猜 FULL。
            val qqCoverageCache = java.util.concurrent.ConcurrentHashMap<
                top.zoyn.xkbot.api.history.ConversationKey,
                Pair<top.zoyn.xkbot.api.history.CoverageKind, Long>,
                >()
            qqCoverageOf = { scope ->
                val now = System.currentTimeMillis()
                val cached = qqCoverageCache[scope]
                if (cached != null && cached.second > now) {
                    cached.first
                } else {
                    val kind = runCatching {
                        val groupId = scope.conversationId.toLongOrNull()
                            ?: return@runCatching top.zoyn.xkbot.api.history.CoverageKind.UNKNOWN
                        val state = qqGroupAdmin.botState(scope.botId, groupId)
                        top.zoyn.xkbot.app.history.coverageKindOfRecvMsgSetting(state?.recvMsgSetting)
                    }.getOrElse {
                        logger.debug("查询官方 Bot 群接收设置失败（{}）：{}", scope, it.message)
                        top.zoyn.xkbot.api.history.CoverageKind.UNKNOWN
                    }
                    // 平台侧设置变动不频繁，缓存 5 分钟避免每次查询都打接口
                    qqCoverageCache[scope] = kind to (now + 5 * 60 * 1000L)
                    kind
                }
            }
            logger.info("QQ 官方 Bot 连接数: {}", qqAdapter.connectionInfos().size)

            val profileManager = top.zoyn.xkbot.app.web.BotProfileManager(
                store = profileStore,
                runtime = object : top.zoyn.xkbot.app.web.BotProfileManager.BotProfileRuntime {
                    override suspend fun install(profile: top.zoyn.xkbot.app.web.BotProfileRecord) {
                        if (profile.type == "qq-official") {
                            qqAdapter.installProfile(profile.toQqProfile())
                        } else {
                            adapter.installManagedProfile(profile.toManagedProfile())
                        }
                    }

                    override suspend fun replace(profile: top.zoyn.xkbot.app.web.BotProfileRecord) {
                        if (profile.type == "qq-official") {
                            qqAdapter.replaceProfile(profile.toQqProfile())
                        } else {
                            adapter.replaceManagedProfile(profile.toManagedProfile())
                        }
                    }

                    override suspend fun remove(id: String) {
                        // 类型可能刚被改动，两边都尝试移除
                        adapter.removeManagedProfile(id)
                        qqAdapter.removeProfile(id)
                    }

                    override fun list(): List<top.zoyn.xkbot.web.service.BotProfileDto> {
                        val oneBotInfos = adapter.connectionInfos()
                            .filter { it.profileId != null }
                            .associateBy { it.profileId }
                        val qqInfos = qqAdapter.connectionInfos()
                            .filter { it.profileId != null }
                            .associateBy { it.profileId }
                        val now = System.currentTimeMillis()
                        return profileStore.load().map { record ->
                            val qq = qqInfos[record.id]
                            val oneBot = oneBotInfos[record.id]
                            val isQq = record.type == "qq-official"
                            top.zoyn.xkbot.web.service.BotProfileDto(
                                id = record.id,
                                name = record.name,
                                type = record.type,
                                url = record.url,
                                host = record.host,
                                port = record.port,
                                path = record.path,
                                tokenConfigured = record.accessToken.isNotEmpty(),
                                connected = if (isQq) (qq?.isConnected ?: false) else (oneBot?.isConnected ?: false),
                                botId = if (isQq) qq?.botId else oneBot?.botId,
                                lastHeartbeatAgoMs = (if (isQq) qq?.lastHeartbeatAtMs else oneBot?.lastHeartbeatAtMs)
                                    ?.takeIf { it > 0L }
                                    ?.let { now - it },
                                sessionLabel = (if (isQq) qq?.sessionLabel else oneBot?.sessionLabel).orEmpty(),
                                canReconnect = if (isQq) {
                                    qq?.canReconnect ?: (record.receiveMode != "webhook")
                                } else {
                                    oneBot?.canReconnect ?: (record.type == "forward")
                                },
                                appId = if (isQq) record.appId else "",
                                receiveMode = if (isQq) record.receiveMode else "",
                                secretConfigured = isQq && record.clientSecret.isNotEmpty(),
                                webhookUrl = qq?.webhookUrl,
                                webhookHost = if (isQq) record.webhookHost else "",
                                webhookPort = if (isQq) record.webhookPort else 0,
                                webhookPath = if (isQq) record.webhookPath else "",
                                memberEvents = isQq && record.memberEvents,
                                interaction = isQq && record.interaction,
                                allowActiveMessage = isQq && record.allowActiveMessage,
                                degradeUnsupported = !isQq || record.degradeUnsupported,
                                apiBase = if (isQq) record.apiBase else "",
                            )
                        }
                    }
                },
            )

            // 6. 插件
            val watch = ConfigWatchService(
                scope = context.scope,
                eventBus = context.eventBus,
                configLoader = configLoader,
            ).also {
                it.start()
                configWatchService = it
            }
            pluginManager = JarPluginManager(
                pluginsDirectory = pluginsDir,
                botProvider = ::oneBotBotClientOrNoOp,
                eventBus = context.eventBus,
                commands = commandRegistry,
                permissionService = permissionManager.service,
                permissionRegistry = permissionRegistry,
                configLoader = configLoader,
                configSerializer = configSerializer,
                configWatchService = watch,
                storage = storage,
                scheduler = context.scheduler,
                services = context.services,
                webUiFactory = pluginWeb.webUiFactory,
                chatHistoryService = historyRuntime.service,
            ).also {
                // 状态监听须在 loadAll 之前接上，启动期的 enabled / failed 也会发布 plugin.state
                overviewWiring.attachPluginManager(it)
                pluginWeb.attachPluginManager(it)
                it.loadAll()
                it.enableAll()
            }

            // 6.5 插件加载完成后合并命令统计中的别名条目（消除历史残留）
            val mergedCount = CommandStats.mergeAliases { name ->
                top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry.resolveAlias(name)
            }
            if (mergedCount > 0) {
                logger.info("命令统计: 合并了 {} 条别名条目到主命令", mergedCount)
            }

            // 6.6 启动 Web 控制台（可选）
            if (config.webConsole.enabled) {
                // 关键安全事件审计持久化（auth.* / account.login* 等异步落盘，30 天保留 + 10 万行兜底）
                val auditPersistence = top.zoyn.xkbot.web.service.AuditPersistence(
                    dataSource = storage.dataSource(),
                    parentScope = context.scope,
                )
                val auditLogService = top.zoyn.xkbot.web.service.AuditLogService(
                    persistence = auditPersistence,
                    eventHub = eventHub,
                )
                // 每天清理一次老审计条目；首次延迟 10-60 分钟随机抖动，避免多实例齐刷刷
                run {
                    val initialMinutes = 10L +
                        java.util.concurrent.ThreadLocalRandom.current().nextLong(0L, 50L)
                    context.scheduler.repeat(
                        initialDelay = kotlin.time.Duration.parse("${initialMinutes}m"),
                        period = kotlin.time.Duration.parse("1d"),
                    ) {
                        runCatching { auditPersistence.purgeOld() }
                    }
                }
                // 把审计服务暴露给 BrigadierCommandRegistry，让 QQ 群命令 / 控制台 stdin
                // 也能写入审计；进程退出 / Web 关停时会通过 ref.set(null) 清回收
                auditLogServiceRef.set(auditLogService)
                val botInfoProvider: () -> List<top.zoyn.xkbot.web.service.BotInfo> = {
                    buildBotInfos(oneBotAdapter, qqBotAdapter, context.bots.all())
                }
                val statusService = top.zoyn.xkbot.web.service.StatusService(
                    versionProvider = { VERSION },
                    startTimeProvider = { startTime },
                    botsProvider = botInfoProvider,
                    pluginsCountProvider = { pluginManager?.loadedDescriptions()?.size ?: 0 },
                )
                val botConnectionService = top.zoyn.xkbot.web.service.BotConnectionService(
                    listProvider = botInfoProvider,
                    reconnectAction = { label ->
                        val result = if (label.startsWith("qq:")) {
                            val qq = qqBotAdapter
                            if (qq == null) {
                                top.zoyn.xkbot.web.service.BotReconnectResult(false, "QQ 官方 Bot 适配器未启用")
                            } else {
                                when (val r = qq.reconnect(label)) {
                                    top.zoyn.xkbot.protocol.qqbot.QqReconnectResult.Success ->
                                        top.zoyn.xkbot.web.service.BotReconnectResult(true, "已发出重连指令: $label")
                                    top.zoyn.xkbot.protocol.qqbot.QqReconnectResult.NotFound ->
                                        top.zoyn.xkbot.web.service.BotReconnectResult(false, "找不到连接 $label")
                                    is top.zoyn.xkbot.protocol.qqbot.QqReconnectResult.Failed ->
                                        top.zoyn.xkbot.web.service.BotReconnectResult(
                                            false,
                                            "重连失败: ${r.cause.message ?: r.cause.javaClass.simpleName}",
                                        )
                                }
                            }
                        } else {
                            val adapter = oneBotAdapter
                            if (adapter == null) {
                                top.zoyn.xkbot.web.service.BotReconnectResult(false, "OneBot 适配器未启用")
                            } else {
                                val r = adapter.reconnect(label)
                                top.zoyn.xkbot.web.service.BotReconnectResult(
                                    ok = r is top.zoyn.xkbot.protocol.onebot.ReconnectResult.Success,
                                    message = formatReconnectResult(label, r),
                                )
                            }
                        }
                        auditLogService.record(
                            source = "web",
                            type = "bot.reconnect",
                            target = label,
                            ok = result.ok,
                            message = result.message,
                        )
                        result
                    },
                    profileListProvider = { profileManager.profiles() },
                    createProfileAction = { request ->
                        val result = profileManager.create(request)
                        auditLogService.record("web", "bot.profile.create", request.name, result.ok, result.message)
                        result
                    },
                    updateProfileAction = { id, request ->
                        val result = profileManager.update(id, request)
                        auditLogService.record("web", "bot.profile.update", id, result.ok, result.message)
                        result
                    },
                    deleteProfileAction = { id ->
                        val result = profileManager.delete(id)
                        auditLogService.record("web", "bot.profile.delete", id, result.ok, result.message)
                        result
                    },
                )
                val pluginService = top.zoyn.xkbot.web.service.PluginService(
                    // 已加载 + plugins/ 里未加载的 jar，含 state / file / commands / resources / error（API-CONTRACT §6）
                    provider = { overviewWiring.pluginDtos() },
                    failuresProvider = { overviewWiring.pluginFailures() },
                    onLoad = { id ->
                        val pm = pluginManager
                        val result = if (pm == null) {
                            top.zoyn.xkbot.web.service.PluginActionResult(false, "插件管理器未就绪")
                        } else {
                            val r = pm.loadPlugin(id)
                            top.zoyn.xkbot.web.service.PluginActionResult(
                                ok = r is PluginLoadResult.Success,
                                message = formatLoadResult(id, r),
                            )
                        }
                        auditLogService.record("web", "plugin.load", id, result.ok, result.message)
                        result
                    },
                    onUnload = { id ->
                        val pm = pluginManager
                        val result = if (pm == null) {
                            top.zoyn.xkbot.web.service.PluginActionResult(false, "插件管理器未就绪")
                        } else {
                            val r = pm.unloadPlugin(id)
                            top.zoyn.xkbot.web.service.PluginActionResult(
                                ok = r is PluginUnloadResult.Success,
                                message = formatUnloadResult(id, r),
                            )
                        }
                        auditLogService.record("web", "plugin.unload", id, result.ok, result.message)
                        result
                    },
                    onReload = { id ->
                        val pm = pluginManager
                        val result = if (pm == null) {
                            top.zoyn.xkbot.web.service.PluginActionResult(false, "插件管理器未就绪")
                        } else {
                            val r = pm.reloadPlugin(id)
                            top.zoyn.xkbot.web.service.PluginActionResult(
                                ok = r is PluginReloadResult.Success,
                                message = formatReloadResult(id, r),
                            )
                        }
                        auditLogService.record("web", "plugin.reload", id, result.ok, result.message)
                        result
                    },
                )
                val statsService = top.zoyn.xkbot.web.service.CommandStatsService {
                    val items = CommandStats.snapshot().map {
                        top.zoyn.xkbot.web.service.CommandStatItem(
                            command = it.command,
                            count = it.count,
                            lastExecutedAtMs = it.lastExecutedAt,
                        )
                    }
                    val latency = CommandStats.latencySnapshot()?.let {
                        top.zoyn.xkbot.web.service.LatencyStats(
                            avgMs = it.avgMs,
                            p95Ms = it.p95Ms,
                            maxMs = it.maxMs,
                            sampleCount = it.sampleCount,
                        )
                    }
                    top.zoyn.xkbot.web.service.CommandStatsDto(
                        totalCount = CommandStats.totalCount(),
                        items = items,
                        latency = latency,
                    )
                }
                val configService = top.zoyn.xkbot.web.service.ConfigService { ConfigDtoMapper.toConfigDto(config) }
                val cooldownService = top.zoyn.xkbot.web.service.CooldownService(
                    provider = {
                        CooldownEngine.inspect().map { rule ->
                            val spec = CooldownEngine.ruleSpec(rule.name)
                            val windowMs = spec?.window?.inWholeMilliseconds ?: 0L
                            top.zoyn.xkbot.web.service.CooldownRuleDto(
                                name = rule.name,
                                activeEntries = rule.activeEntries.map { e ->
                                    top.zoyn.xkbot.web.service.CooldownEntryDto(
                                        keyEncoded = e.keyEncoded,
                                        remainMillis = e.remainMillis,
                                    )
                                },
                                scope = spec?.scope?.name.orEmpty(),
                                strategy = spec?.strategy?.name.orEmpty(),
                                windowMs = windowMs,
                                window = top.zoyn.xkbot.web.service.formatCooldownWindow(windowMs),
                                capacity = spec?.capacity ?: 0,
                                persistent = spec?.persistent ?: false,
                                // 引擎不记录规则归属的插件
                                plugin = null,
                            )
                        }
                    },
                    resetEntryAction = { rule, keyEncoded ->
                        val ok = CooldownEngine.resetEntry(rule, keyEncoded)
                        auditLogService.record(
                            source = "web",
                            type = "cooldown.reset.entry",
                            target = "rule=$rule key=$keyEncoded",
                            ok = ok,
                            message = if (ok) "已重置该桶" else "桶不存在或规则未构造",
                        )
                        top.zoyn.xkbot.web.service.CooldownActionResult(
                            ok = ok,
                            message = if (ok) "已重置：$keyEncoded" else "未找到该冷却桶（可能已过期）",
                        )
                    },
                    resetRuleAction = { rule ->
                        val ok = CooldownEngine.resetByName(rule)
                        auditLogService.record(
                            source = "web",
                            type = "cooldown.reset.rule",
                            target = "rule=$rule",
                            ok = ok,
                            message = if (ok) "已清空该规则全部桶" else "规则未构造（无活跃桶）",
                        )
                        top.zoyn.xkbot.web.service.CooldownActionResult(
                            ok = ok,
                            message = if (ok) "已清空规则「$rule」的全部冷却" else "该规则当前无活跃桶",
                        )
                    },
                    resetAllAction = {
                        CooldownEngine.resetAll()
                        auditLogService.record(
                            source = "web",
                            type = "cooldown.reset.all",
                            target = "all",
                            ok = true,
                            message = "已清空全部内联冷却",
                        )
                        top.zoyn.xkbot.web.service.CooldownActionResult(true, "已清空全部冷却")
                    },
                )
                val groupService = top.zoyn.xkbot.web.service.GroupService(
                    botsProvider = { context.bots.all().map { it.id } },
                    listAction = { botId ->
                        val bot = context.bots.all().find { it.id == botId }
                        if (bot == null) {
                            top.zoyn.xkbot.web.service.GroupListResult(false, "找不到 Bot $botId")
                        } else {
                            try {
                                val list = bot.client.getGroupList()
                                top.zoyn.xkbot.web.service.GroupListResult(
                                    ok = true,
                                    groups = list.map { g ->
                                        top.zoyn.xkbot.web.service.GroupDto(
                                            botId = botId,
                                            groupId = g.groupId,
                                            groupName = g.groupName,
                                            memberCount = g.memberCount,
                                            maxMemberCount = g.maxMemberCount,
                                        )
                                    },
                                )
                            } catch (e: UnsupportedOperationException) {
                                top.zoyn.xkbot.web.service.GroupListResult(
                                    false, "当前 Bot 协议不支持 getGroupList: ${e.message}"
                                )
                            } catch (t: Throwable) {
                                logger.warn("Web 控制台查询群列表失败 botId={}", botId, t)
                                top.zoyn.xkbot.web.service.GroupListResult(
                                    false, "查询失败: ${t.message ?: t::class.simpleName}"
                                )
                            }
                        }
                    },
                    sendMessageAction = { botId, groupId, text ->
                        val bot = context.bots.all().find { it.id == botId }
                        // 审计 target 截断 200 字符避免长文消息污染审计页
                        val previewText = if (text.length > 200) "${text.take(200)}…" else text
                        val auditTarget = "bot=$botId group=$groupId text=$previewText"
                        val result = if (bot == null) {
                            top.zoyn.xkbot.web.service.SendGroupMessageResult(false, "找不到 Bot $botId")
                        } else {
                            try {
                                val receipt = bot.client.sendGroupMessage(groupId, text)
                                top.zoyn.xkbot.web.service.SendGroupMessageResult(
                                    ok = true,
                                    message = "已发送",
                                    messageId = receipt.messageId,
                                )
                            } catch (e: UnsupportedOperationException) {
                                top.zoyn.xkbot.web.service.SendGroupMessageResult(
                                    false, "当前 Bot 协议不支持 sendGroupMessage: ${e.message}"
                                )
                            } catch (t: Throwable) {
                                logger.warn(
                                    "Web 控制台发送群消息失败 botId={} groupId={}",
                                    botId, groupId, t,
                                )
                                top.zoyn.xkbot.web.service.SendGroupMessageResult(
                                    false, "发送失败: ${t.message ?: t::class.simpleName}",
                                )
                            }
                        }
                        auditLogService.record(
                            source = "web",
                            type = "bot.group.message",
                            target = auditTarget,
                            ok = result.ok,
                            message = result.message + (result.messageId?.let { " messageId=$it" } ?: ""),
                        )
                        result
                    },
                )
                val commandExecService = top.zoyn.xkbot.web.service.CommandExecService { payload ->
                    val result = executeWebCommand(payload, config.command.prefixes)
                    // payload 截断 200 字符防超长污染审计页面
                    val targetSummary = if (payload.length > 200) "${payload.take(200)}…" else payload
                    val auditMessage = when (result.status) {
                        "executed" -> "exit=${result.exitCode} 耗时${result.elapsedMs}ms"
                        "cooling" -> "冷却中，剩余${result.remainMillis}ms"
                        else -> result.errorMessage.orEmpty()
                    }
                    auditLogService.record(
                        source = "web",
                        type = "command.exec",
                        target = targetSummary,
                        ok = result.status == "executed",
                        message = auditMessage,
                    )
                    result
                }
                val permissionService = buildPermissionWebService(auditLogService)
                // 账号 / 会话存储：复用 storage 的主 H2 DataSource；首启用 adminToken 迁移
                // （非 'change-me' 时 admin 账号密码 = 原 token；否则随机生成并日志显眼打印）
                val accountStore = top.zoyn.xkbot.web.account.AccountStore(
                    dataSource = storage.dataSource(),
                    adminTokenForMigration = config.webConsole.adminToken,
                )
                // IP 白名单存储：静态规则来自 config，动态规则 /web 命令增删并持久化到 H2
                val allowStore = top.zoyn.xkbot.web.auth.IpAllowStore(
                    dataSource = storage.dataSource(),
                    staticRules = config.webConsole.ipAllowList,
                )
                ipAllowStore = allowStore
                // 真实客户端 IP / HTTPS 判断（API-CONTRACT §1.3）与部署安全统计（总览 security 段读取）
                val addressResolver = top.zoyn.xkbot.web.auth.ClientAddressResolver(
                    trustedProxies = config.webConsole.proxy.trustedProxies,
                    clientIpHeader = config.webConsole.proxy.clientIpHeader,
                )
                val deploymentStats = top.zoyn.xkbot.web.service.DeploymentStats(
                    defaultToken = config.webConsole.adminToken == "change-me",
                    trustedProxiesConfigured = addressResolver.hasTrustedProxies,
                )
                webConsoleDeploymentStats = deploymentStats
                // 总览（GET /api/overview）与申请（/api/requests）
                val overviewService = overviewWiring.overviewService(
                    env = top.zoyn.xkbot.app.web.OverviewEnvConfig(
                        version = VERSION,
                        startedAt = startTime,
                        dbDriver = config.database.driver,
                        publicUrl = config.webConsole.publicUrl,
                        listen = "${config.webConsole.host}:${config.webConsole.port}",
                        trustedProxies = config.webConsole.proxy.trustedProxies,
                        clientIpHeader = config.webConsole.proxy.clientIpHeader,
                    ),
                    deploymentStats = deploymentStats,
                    dataSource = storage.dataSource(),
                    permission = {
                        val active = permissionManager.active()
                        top.zoyn.xkbot.web.overview.PermissionState(
                            configured = config.permission.provider,
                            active = active?.id ?: "noop",
                            // admin 非 null 才支持完整的 Web 权限管理（xkperm 恒有）
                            available = active?.admin() != null,
                        )
                    },
                )
                val requestService = overviewWiring.requestService(auditLogService)
                webConsoleServer = top.zoyn.xkbot.web.WebConsoleServer(
                    host = config.webConsole.host,
                    port = config.webConsole.port,
                    allowRemote = config.webConsole.allowRemote,
                    enableLogStream = config.webConsole.enableLogStream,
                    accountStore = accountStore,
                    statusService = statusService,
                    pluginService = pluginService,
                    commandStatsService = statsService,
                    botConnectionService = botConnectionService,
                    configService = configService,
                    cooldownService = cooldownService,
                    groupService = groupService,
                    commandExecService = commandExecService,
                    auditLogService = auditLogService,
                    permissionWebService = permissionService,
                    ipAllowStore = allowStore,
                    auditPersistence = auditPersistence,
                    addressResolver = addressResolver,
                    publicUrl = config.webConsole.publicUrl,
                    pluginIsolation = config.webConsole.pluginIsolation,
                    entryCode = config.webConsole.entryCode,
                    deploymentStats = deploymentStats,
                    eventHub = eventHub,
                    overviewService = overviewService,
                    requestService = requestService,
                    webUiRegistry = pluginWeb.registry,
                    pluginConfigAccess = pluginWeb.configAccess,
                ).also { it.start() }
                // 启动事件本身记一条；让审计页打开就有内容
                auditLogService.record(
                    source = "system",
                    type = "framework.start",
                    target = "XkBot v$VERSION",
                    ok = true,
                    message = "Web 控制台已启动 http://${config.webConsole.host}:${config.webConsole.port}",
                )
            }

            // 7. 控制台命令: 注册 plugin 内置命令，启动 stdin reader
            pluginCommandHandle = commandRegistry.register(
                ConsoleBuiltinCommands.plugin(
                    descriptionsProvider = { pluginManager?.loadedDescriptions().orEmpty() },
                    onLoad = { id -> formatLoadResult(id, pluginManager!!.loadPlugin(id)) },
                    onUnload = { id -> formatUnloadResult(id, pluginManager!!.unloadPlugin(id)) },
                    onReload = { id -> formatReloadResult(id, pluginManager!!.reloadPlugin(id)) },
                )
            )
            statusCommandHandle = commandRegistry.register(
                ConsoleBuiltinCommands.status { buildStatusText() }
            )
            // /perm 命令：权限管理（xkperm 的 admin；noop 时只能看不能改）
            top.zoyn.xkbot.console.PermCommand.declarations().forEach(permissionRegistry::register)
            val permAdmin = permissionManager.active()?.admin()
            permCommandHandle = commandRegistry.register(
                if (permAdmin != null) {
                    top.zoyn.xkbot.console.PermCommand.build(permAdmin, permissionRegistry)
                } else {
                    top.zoyn.xkbot.console.PermCommand.buildUnsupported()
                }
            )
            // /qqid 命令：查询官方 Bot 的 openid ↔ 数字 ID 映射（仅控制台来源可用）
            qqCommandHandle = commandRegistry.register(
                top.zoyn.xkbot.console.QqIdConsoleCommands.qqid(
                    listBots = { buildQqBotListText() },
                    lookupUser = { appId, input ->
                        lookupQqMapping(top.zoyn.xkbot.api.qqbot.QqIdKind.USER, appId, input)
                    },
                    lookupGroup = { appId, input ->
                        lookupQqMapping(top.zoyn.xkbot.api.qqbot.QqIdKind.GROUP, appId, input)
                    },
                )
            )
            // /history 命令：聊天记录服务管理（群内作用于当前群，控制台需显式指定作用域）
            commandRegistry.register(
                top.zoyn.xkbot.console.HistoryConsoleCommands.history(
                    statusText = { key ->
                        val runtime = historyRuntimeRef.get()
                        when {
                            runtime == null -> "聊天记录：未初始化"
                            key == null -> runtime.statusText()
                            else -> buildString {
                                append(runtime.statusText())
                                append("\n作用域：").append(key.platform).append(" / bot=").append(key.botId)
                                    .append(" / 群 ").append(key.conversationId)
                                runCatching { runtime.service.status(key) }
                                    .onSuccess { st ->
                                        append("\n采集：").append(if (st.collecting) "开启" else "关闭")
                                        append("；服务状态：").append(st.state)
                                        append("；可读：").append(if (st.readable) "是" else "否")
                                        if (st.message.isNotBlank()) append("；说明：").append(st.message)
                                    }
                                    .onFailure { append("\n采集状态读取失败：").append(it.message) }
                                runCatching {
                                    runtime.service.query(
                                        top.zoyn.xkbot.api.history.HistoryQuery(scope = key, limit = 1),
                                    )
                                }.onSuccess { page ->
                                    append("\n覆盖：").append(page.coverage.kind)
                                    append("；已知缺口：").append(page.coverage.gapCount)
                                    page.coverage.collectingSince?.let { since ->
                                        append("；开始采集：").append(
                                            java.time.Instant.ofEpochMilli(since)
                                                .atZone(java.time.ZoneId.systemDefault())
                                                .format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm")),
                                        )
                                    }
                                }.onFailure { append("\n覆盖范围读取失败：").append(it.message) }
                            }
                        }
                    },
                    setEnabled = { key, enabled ->
                        val runtime = historyRuntimeRef.get()
                        when {
                            runtime == null -> "聊天记录：未初始化"
                            enabled -> {
                                runtime.setScopeEnabled(key, true)
                                "已开启采集：${key.platform} / bot=${key.botId} / 群 ${key.conversationId}"
                            }
                            else -> {
                                runtime.setScopeEnabled(key, false)
                                "已关闭采集（已存历史保留）：${key.platform} / bot=${key.botId} / 群 ${key.conversationId}"
                            }
                        }
                    },
                    enableAll = {
                        val runtime = historyRuntimeRef.get()
                        if (runtime == null) {
                            "聊天记录：未初始化"
                        } else {
                            val scopes = collectKnownScopes()
                            val count = runtime.enableAll(scopes)
                            "已批量开启 $count 个会话（已知会话 ${scopes.size} 个）"
                        }
                    },
                ),
            )
            // /web 命令：仅在 Web 控制台启用时注册，操作 IP 白名单
            ipAllowStore?.let { allowStore ->
                webCommandHandle = commandRegistry.register(
                    ConsoleBuiltinCommands.web(
                        addAction = { ip, addedBy ->
                            when (allowStore.add(ip, addedBy)) {
                                top.zoyn.xkbot.web.auth.IpAllowStore.AddResult.OK -> {
                                    auditLogServiceRef.get()?.record(
                                        source = "command",
                                        type = "web.ip.allow",
                                        target = "ip=$ip by=${addedBy ?: "?"}",
                                        ok = true,
                                        message = "已加入 IP 白名单",
                                    )
                                    "已将 $ip 加入 Web 控制台白名单。白名单生效中，仅名单内 IP（含本机）可访问。"
                                }
                                top.zoyn.xkbot.web.auth.IpAllowStore.AddResult.INVALID ->
                                    "格式不合法：$ip。请填精确 IP（如 1.2.3.4）或 CIDR 网段（如 1.2.3.0/24）。"
                                top.zoyn.xkbot.web.auth.IpAllowStore.AddResult.ALREADY_EXISTS ->
                                    "$ip 已在白名单中，无需重复添加。"
                            }
                        },
                        removeAction = { ip ->
                            if (allowStore.remove(ip)) {
                                auditLogServiceRef.get()?.record(
                                    source = "command",
                                    type = "web.ip.remove",
                                    target = "ip=$ip",
                                    ok = true,
                                    message = "已从 IP 白名单移除",
                                )
                                val emptied = if (allowStore.allowAll) "（白名单已空，恢复放行所有）" else ""
                                "已从白名单移除 $ip。$emptied"
                            } else {
                                "$ip 不在动态白名单中（注意：config 里的静态规则无法用命令删除）。"
                            }
                        },
                        resetAction = { confirm ->
                            val server = webConsoleServer
                            when {
                                server == null -> "Web 控制台未启动，无法重置账号。"
                                !confirm -> {
                                    val n = server.accountCount()
                                    if (n == 0) {
                                        "当前没有任何 Web 账号（已处于初始化状态）。安装码见启动日志，浏览器打开控制台会进入 /setup。"
                                    } else {
                                        "将删除全部 $n 个 Web 账号及其登录会话，并重新生成安装码，控制台回到首次初始化流程。" +
                                            "确认请执行 /web reset confirm"
                                    }
                                }
                                else -> {
                                    val n = server.resetAccounts()
                                    auditLogServiceRef.get()?.record(
                                        source = "command",
                                        type = "web.account.reset",
                                        target = "accounts=$n",
                                        ok = true,
                                        message = "已清空 Web 账号并重新生成安装码",
                                    )
                                    "已删除 $n 个 Web 账号。安装码已打印到服务器日志；" +
                                        "浏览器打开控制台会进入 /setup，填写安装码重新设置管理员用户名和密码。"
                                }
                            }
                        },
                        listAction = {
                            val listing = allowStore.list()
                            buildString {
                                if (allowStore.allowAll) {
                                    append("Web 控制台白名单：未启用（放行所有）。用 /web allow <ip> 添加后即生效。")
                                } else {
                                    append("Web 控制台白名单（生效中，loopback 永久放行）：")
                                    if (listing.staticRules.isNotEmpty()) {
                                        append("\n  [静态/config] ").append(listing.staticRules.joinToString(", "))
                                    }
                                    if (listing.dynamicRules.isNotEmpty()) {
                                        append("\n  [动态/命令] ").append(listing.dynamicRules.joinToString(", "))
                                    }
                                }
                            }
                        },
                    )
                )
            }
            consoleReader = ConsoleCommandReader(
                registry = commandRegistry,
                onExitRequested = { stop() },
            )
            // 优先使用 JLine（tab 补全 + 历史记录），不可用时 fallback 到原始 BufferedReader
            if (isJLineAvailable()) {
                try {
                    jlineReader = JLineConsoleReader(
                        registry = commandRegistry,
                        onExitRequested = { stop() },
                    ).also { it.start() }
                } catch (t: Throwable) {
                    logger.warn("JLine 初始化失败，fallback 到基础控制台: {}", t.message)
                    jlineReader = null
                    consoleReader!!.start()
                }
            } else {
                consoleReader!!.start()
            }

            context.moveTo(top.zoyn.xkbot.api.lifecycle.LifecycleState.ONLINE)
            logger.info("XkBot 启动完成")
        }

        suspend fun shutdown() {
            context.moveTo(top.zoyn.xkbot.api.lifecycle.LifecycleState.STOPPING)
            jlineReader?.stop()
            consoleReader?.stop()
            messageDispatcher?.stop()
            webConsoleServer?.runCatching { close() }
            // 清审计 ref 让 BrigadierCommandRegistry.auditSinkProvider 后续返回 null
            // 避免 webConsole 关停后的命令派发还往已清空的 service 写
            auditLogServiceRef.set(null)
            pluginCommandHandle?.runCatching { close() }
            statusCommandHandle?.runCatching { close() }
            permCommandHandle?.runCatching { close() }
            webCommandHandle?.runCatching { close() }
            overviewWiring.runCatching { close() }
            pluginManager?.disableAll()
            configWatchService?.runCatching { close() }
            oneBotAdapter?.stop()
            // QQ 官方 Bot：先停适配器（关闭 WS 连接与 Webhook 监听）再关协程作用域，
            // 否则网关协程会被作用域取消，表现为未处理的取消异常
            qqBotAdapter?.runCatching { stop() }
            // 等所有未刷盘的冷却快照写入完成；超时不再等
            // 历史服务最后停：协议已停、在途事件处理完，再排空写入队列
            historyRuntimeRef.get()?.runCatching { stop() }
            historyRuntimeRef.set(null)
            CooldownInstaller.shutdown()
            // 命令统计刷盘
            CommandStats.flush()
            storage.close()
            context.close()
            context.moveTo(top.zoyn.xkbot.api.lifecycle.LifecycleState.STOPPED)
            logger.info("XkBot 已关停")
        }

        override fun close() {
            runBlocking { shutdown() }
        }

        private fun oneBotBotClientOrNoOp(): top.zoyn.xkbot.api.bot.BotClient {
            // 优先返回 OneBot 的 Bot：老插件按 QQ 号编程，官方 Bot 的数字 ID 是映射值，
            // 拿它做主动发送极易失败。
            val registered = context.bots.all()
            registered.firstOrNull { it.platform == "onebot11" }?.client?.let { return it }
            registered.firstOrNull()?.client?.let { return it }
            return NoopBotClient()
        }

        private fun formatLoadResult(id: String, result: PluginLoadResult): String = when (result) {
            is PluginLoadResult.Success -> "插件 $id 加载成功"
            is PluginLoadResult.NotFound -> "plugins/ 目录下找不到 id 为 $id 的插件 jar"
            is PluginLoadResult.AlreadyLoaded -> "插件 $id 已加载，如需重载请使用 /plugin reload $id"
            is PluginLoadResult.MissingDependency -> "插件 $id 缺少依赖: ${result.missing.joinToString(", ")}"
            is PluginLoadResult.Failed -> "插件 $id 加载失败: ${result.cause.message}"
        }

        private fun formatUnloadResult(id: String, result: PluginUnloadResult): String = when (result) {
            is PluginUnloadResult.Success -> "插件 $id 已卸载"
            is PluginUnloadResult.NotFound -> "插件 $id 未加载"
            is PluginUnloadResult.DependedBy -> "无法卸载 $id: 被以下插件依赖: ${result.dependents.joinToString(", ")}"
            is PluginUnloadResult.Failed -> "插件 $id 卸载失败: ${result.cause.message}"
        }

        private fun formatReloadResult(id: String, result: PluginReloadResult): String = when (result) {
            is PluginReloadResult.Success -> "插件 $id 重载成功"
            is PluginReloadResult.UnloadFailed -> "插件 $id 重载失败（卸载阶段）: ${formatUnloadResult(id, result.reason)}"
            is PluginReloadResult.LoadFailed -> "插件 $id 重载失败（加载阶段）: ${formatLoadResult(id, result.reason)}"
        }

        private fun formatReconnectResult(
            label: String,
            result: top.zoyn.xkbot.protocol.onebot.ReconnectResult,
        ): String = when (result) {
            is top.zoyn.xkbot.protocol.onebot.ReconnectResult.Success -> "已发出重连指令: $label"
            is top.zoyn.xkbot.protocol.onebot.ReconnectResult.NotFound -> "找不到连接 $label"
            is top.zoyn.xkbot.protocol.onebot.ReconnectResult.NotSupported ->
                "连接 $label 不支持主动重连（反向 WS 由对端发起）"
            is top.zoyn.xkbot.protocol.onebot.ReconnectResult.Failed ->
                "重连 $label 失败: ${result.cause.message}"
        }

        /** `/qqid bots`：列出已配置的官方 Bot。 */
        private fun buildQqBotListText(): String {
            val infos = qqBotAdapter?.connectionInfos().orEmpty()
            if (infos.isEmpty()) {
                return "尚未配置 QQ 官方 Bot。请在 Web 控制台「Bot 连接」新增类型为 QQ 官方 Bot 的连接。"
            }
            return buildString {
                append("已配置 ").append(infos.size).append(" 个 QQ 官方 Bot：")
                for (info in infos) {
                    append("\n- ").append(info.name ?: info.profileId).append(" · AppID ").append(info.appId)
                        .append(" · ").append(if (info.receiveMode == top.zoyn.xkbot.protocol.qqbot.QqReceiveMode.WEBHOOK) "Webhook" else "WebSocket")
                        .append(" · ").append(if (info.isConnected) "在线" else "离线")
                }
            }
        }

        /**
         * `/qqid user|group <数字ID|openid> [AppID]` 的查询实现。
         *
         * 输入为纯数字且不超过 14 位时按框架数字 ID 反查，否则按 openid 正查。
         * 未指定 AppID 时在全部官方 Bot 中查找（openid 按机器人隔离，多 Bot 可能命中多条）。
         */
        private fun lookupQqMapping(
            kind: top.zoyn.xkbot.api.qqbot.QqIdKind,
            appId: String?,
            input: String,
        ): String {
            val mapper = qqIdMapper ?: return "QQ 官方 Bot 尚未初始化。"
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return "请提供数字 ID 或 openid。"

            val candidates = if (!appId.isNullOrEmpty()) {
                listOf(appId)
            } else {
                qqBotAdapter?.profiles()?.map { it.appId }?.distinct().orEmpty().ifEmpty {
                    return "尚未配置 QQ 官方 Bot，无法解析 openid。可在 Web 控制台新增 QQ 官方 Bot 连接。"
                }
            }

            val numeric = trimmed.length < 15 && trimmed.all { it.isDigit() }
            val records = candidates.mapNotNull { candidateAppId ->
                kotlinx.coroutines.runBlocking {
                    if (numeric) {
                        mapper.recordByMappedId(candidateAppId, kind, trimmed.toLong())
                    } else {
                        mapper.record(candidateAppId, kind, trimmed)
                    }
                }
            }

            if (records.isEmpty()) {
                return if (numeric) {
                    "未找到数字 ID $trimmed 的${kindLabel(kind)}映射。该 ID 可能来自其它机器人，或用户还没发过消息。"
                } else {
                    "未找到 openid $trimmed 的${kindLabel(kind)}映射。请确认 openid 是否正确，或该用户尚未与机器人交互。"
                }
            }

            return records.joinToString("\n\n") { record ->
                buildString {
                    append("AppID: ").append(record.appId).append('\n')
                    append("类型: ").append(kindLabel(kind)).append('\n')
                    append("数字 ID: ").append(record.mappedId).append('\n')
                    append("openid: ").append(record.openId).append('\n')
                    record.unionOpenId?.takeIf { it.isNotEmpty() }?.let { append("union openid: ").append(it).append('\n') }
                    record.nickname?.takeIf { it.isNotEmpty() }?.let { append("昵称: ").append(it).append('\n') }
                    append("首次出现: ").append(formatEpochMillis(record.firstSeen)).append('\n')
                    append("最后出现: ").append(formatEpochMillis(record.lastSeen)).append('\n')
                    append("授权示例: /perm user ").append(record.mappedId)
                        .append(" node set <权限节点> true")
                }
            }
        }

        private fun kindLabel(kind: top.zoyn.xkbot.api.qqbot.QqIdKind): String =
            if (kind == top.zoyn.xkbot.api.qqbot.QqIdKind.USER) "用户" else "群"

        private fun formatEpochMillis(value: Long): String {
            if (value <= 0L) return "-"
            return java.time.Instant.ofEpochMilli(value)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
        }

        /**
         * 把 [top.zoyn.xkbot.protocol.onebot.OneBotAdapter.connectionInfos] 与 [BotRegistry.all]
         * 关联，输出供 Web 控制台使用的 [top.zoyn.xkbot.web.service.BotInfo] 列表。
         *
         * 关联策略：用 `botId` 做 key 把已注册 [Bot.platform] 拼回去；找不到时 platform 用空字符串
         * （连接尚未握手 / 已断开仍保留时常见）。
         */
        /** 配置段 → 历史运行时设置。 */
        private fun top.zoyn.xkbot.config.HistoryConfig.toHistorySettings(): top.zoyn.xkbot.history.HistorySettings =
            top.zoyn.xkbot.history.HistorySettings(
                enabled = enabled,
                retentionDays = retentionDays,
                tombstoneRetentionDays = tombstoneRetentionDays,
                maxRowsTotal = maxRowsTotal,
                recordOutgoing = recordOutgoing,
                queueCapacity = queueCapacity,
                batchSize = batchSize,
                flushIntervalMillis = flushIntervalMillis,
                enqueueTimeoutMillis = enqueueTimeoutMillis,
                snapshotTimeoutMillis = snapshotTimeoutMillis,
                shutdownTimeoutMillis = shutdownTimeoutMillis,
                maxPageSize = maxPageSize,
                cursorTtlMillis = cursorTtlMillis,
                keywordMaxLookbackDays = keywordMaxLookbackDays,
            )

        /**
         * 收集"机器人已知的会话"，供 `/history enable all` 使用。
         *
         * 逐个 Bot 调 `getGroupList()`；失败（离线、协议不支持）只跳过并记 debug，不影响其它 Bot。
         */
        private suspend fun collectKnownScopes(): List<top.zoyn.xkbot.api.history.ConversationKey> {
            val result = mutableListOf<top.zoyn.xkbot.api.history.ConversationKey>()
            for (bot in context.bots.all()) {
                val groups = runCatching { bot.client.getGroupList() }
                    .onFailure { logger.debug("获取 bot {} 的群列表失败：{}", bot.id, it.message) }
                    .getOrDefault(emptyList())
                for (group in groups) {
                    result += top.zoyn.xkbot.api.history.ConversationKey(
                        platform = bot.platform,
                        botId = bot.id,
                        type = top.zoyn.xkbot.api.history.ConversationType.GROUP,
                        conversationId = group.groupId.toString(),
                    )
                }
            }
            return result
        }

        private fun buildBotInfos(
            adapter: top.zoyn.xkbot.protocol.onebot.OneBotAdapter?,
            qqAdapter: top.zoyn.xkbot.protocol.qqbot.QqBotAdapter?,
            registeredBots: List<top.zoyn.xkbot.api.bot.Bot>,
        ): List<top.zoyn.xkbot.web.service.BotInfo> {
            val infos = adapter?.connectionInfos().orEmpty()
            val qqInfos = qqAdapter?.connectionInfos().orEmpty()
            if (infos.isEmpty() && qqInfos.isEmpty()) {
                // 两个适配器都没有连接时退回旧行为：仅展示已注册的 bot，不带连接维度
                return registeredBots.map {
                    top.zoyn.xkbot.web.service.BotInfo(
                        id = it.id,
                        platform = it.platform,
                        connected = true,
                    )
                }
            }
            val platformById = registeredBots.associate { it.id to it.platform }
            val now = System.currentTimeMillis()
            val oneBot = infos.map { info ->
                val botId = info.botId ?: 0L
                val platform = platformById[botId].orEmpty()
                val ago = if (info.lastHeartbeatAtMs > 0L) now - info.lastHeartbeatAtMs else null
                top.zoyn.xkbot.web.service.BotInfo(
                    id = botId,
                    platform = platform,
                    sessionLabel = info.sessionLabel,
                    connectionType = info.connectionType.name.lowercase(),
                    connected = info.isConnected,
                    lastHeartbeatAgoMs = ago,
                    canReconnect = info.canReconnect,
                )
            }
            val qq = qqInfos.map { info ->
                val botId = info.botId ?: 0L
                val platform = platformById[botId] ?: top.zoyn.xkbot.api.qqbot.QqPlatform.PLATFORM
                val ago = if (info.lastHeartbeatAtMs > 0L) now - info.lastHeartbeatAtMs else null
                top.zoyn.xkbot.web.service.BotInfo(
                    id = botId,
                    platform = platform,
                    sessionLabel = info.sessionLabel,
                    connectionType = if (info.receiveMode == top.zoyn.xkbot.protocol.qqbot.QqReceiveMode.WEBHOOK) {
                        "qq-webhook"
                    } else {
                        "qq-ws"
                    },
                    connected = info.isConnected,
                    lastHeartbeatAgoMs = ago,
                    canReconnect = info.canReconnect,
                )
            }
            return oneBot + qq
        }

        /**
         * 处理 Web 控制台 `/api/exec` 的命令执行。
         *
         * - 复用 [top.zoyn.xkbot.api.command.ConsoleCommandSource]：与控制台 stdin 行为完全一致，
         *   `hasPermission` 永真（等于 OP）；reply 输出收集到本地 list 而不是 stdout
         * - 兼容用户带前缀输入：把 `cfg.command.prefixes` 中能匹配上的前缀剥掉一层；多前缀场景
         *   选第一个匹配的，与 [top.zoyn.xkbot.command.MessageDispatcher] 的剥离逻辑一致
         * - 失败时把异常 message + 类型作为 errorMessage 返回；不暴露完整 stack trace 给前端
         */
        private suspend fun executeWebCommand(
            payload: String,
            prefixes: List<String>,
        ): top.zoyn.xkbot.web.service.ExecCommandResult {
            val output = mutableListOf<String>()
            val source = top.zoyn.xkbot.api.command.ConsoleCommandSource(output = { output += it })
            val cleaned = stripCommandPrefix(payload.trim(), prefixes)
            val startNanos = System.nanoTime()
            return try {
                val result = commandRegistry.execute(cleaned, source)
                val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L
                when (result) {
                    is top.zoyn.xkbot.api.command.ExecuteResult.Executed ->
                        top.zoyn.xkbot.web.service.ExecCommandResult(
                            status = "executed",
                            exitCode = result.exitCode,
                            output = output.toList(),
                            elapsedMs = elapsedMs,
                        )
                    is top.zoyn.xkbot.api.command.ExecuteResult.NotMatched ->
                        top.zoyn.xkbot.web.service.ExecCommandResult(
                            status = "not_matched",
                            errorMessage = "未匹配到命令: $cleaned",
                            output = output.toList(),
                            elapsedMs = elapsedMs,
                        )
                    is top.zoyn.xkbot.api.command.ExecuteResult.Cooling ->
                        top.zoyn.xkbot.web.service.ExecCommandResult(
                            status = "cooling",
                            remainMillis = result.remainMillis,
                            output = output.toList(),
                            elapsedMs = elapsedMs,
                        )
                    is top.zoyn.xkbot.api.command.ExecuteResult.Failed ->
                        top.zoyn.xkbot.web.service.ExecCommandResult(
                            status = "failed",
                            errorMessage = result.cause.message ?: result.cause::class.simpleName,
                            output = output.toList(),
                            elapsedMs = elapsedMs,
                        )
                }
            } catch (t: Throwable) {
                logger.warn("Web 控制台执行命令失败 payload={}", cleaned, t)
                top.zoyn.xkbot.web.service.ExecCommandResult(
                    status = "failed",
                    errorMessage = t.message ?: t::class.simpleName,
                    output = output.toList(),
                    elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L,
                )
            }
        }

        /**
         * 剥离一层用户输入的命令前缀。
         *
         * 与 [top.zoyn.xkbot.command.MessageDispatcher] 行为对齐：按 [prefixes] 顺序匹配第一个前缀，
         * 命中即剥离；都不匹配就原样返回（控制台 stdin 不要求前缀）。
         */
        private fun stripCommandPrefix(payload: String, prefixes: List<String>): String {
            for (p in prefixes) {
                if (p.isNotEmpty() && payload.startsWith(p)) {
                    return payload.substring(p.length)
                }
            }
            return payload
        }

        /**
         * 构造 Web 控制台权限管理服务。
         *
         * 激活的 provider 提供 [top.zoyn.xkbot.api.permission.PermissionAdmin] 时挂载完整
         * lambda；否则只暴露 status（available=false），写操作走 service 兜底返回失败。
         *
         * 写操作会埋审计：`permission.user.<set|unset|inherit.add|inherit.remove>` /
         * `permission.group.<...>`。
         */
        private fun buildPermissionWebService(
            auditLogService: top.zoyn.xkbot.web.service.AuditLogService,
        ): top.zoyn.xkbot.web.service.PermissionWebService {
            val active = permissionManager.active()
            val admin = active?.admin()

            val statusProvider = {
                top.zoyn.xkbot.web.service.PermissionStatusDto(
                    provider = active?.id ?: "noop",
                    available = admin != null,
                )
            }

            if (admin == null) {
                return top.zoyn.xkbot.web.service.PermissionWebService(statusProvider = statusProvider)
            }

            return top.zoyn.xkbot.web.service.PermissionWebService(
                statusProvider = statusProvider,
                listUserNodesAction = { qq ->
                    admin.listNodes(top.zoyn.xkbot.api.permission.Holder.User(qq)).map { it.toDto() }
                },
                listGroupsAction = {
                    admin.groups().map { g ->
                        top.zoyn.xkbot.web.service.PermissionGroupDto(
                            name = g.name,
                            displayName = g.displayName,
                            weight = g.weight,
                            builtin = g.builtin,
                        )
                    }
                },
                listGroupNodesAction = { groupName ->
                    admin.listNodes(top.zoyn.xkbot.api.permission.Holder.Group(groupName)).map { it.toDto() }
                },
                setUserNodeAction = { qq, req ->
                    setNodeWithAudit(
                        admin = admin,
                        holder = top.zoyn.xkbot.api.permission.Holder.User(qq),
                        req = req,
                        auditPrefix = "permission.user",
                        auditLogService = auditLogService,
                    )
                },
                setGroupNodeAction = { groupName, req ->
                    setNodeWithAudit(
                        admin = admin,
                        holder = top.zoyn.xkbot.api.permission.Holder.Group(groupName),
                        req = req,
                        auditPrefix = "permission.group",
                        auditLogService = auditLogService,
                    )
                },
                listUserInheritanceAction = { qq ->
                    admin.listParents(top.zoyn.xkbot.api.permission.Holder.User(qq)).map { it.toDto() }
                },
                listGroupInheritanceAction = { groupName ->
                    admin.listParents(top.zoyn.xkbot.api.permission.Holder.Group(groupName)).map { it.toDto() }
                },
                setUserInheritanceAction = { qq, req ->
                    setInheritanceWithAudit(
                        admin = admin,
                        holder = top.zoyn.xkbot.api.permission.Holder.User(qq),
                        req = req,
                        auditPrefix = "permission.user",
                        auditLogService = auditLogService,
                    )
                },
                setGroupInheritanceAction = { childGroup, req ->
                    setInheritanceWithAudit(
                        admin = admin,
                        holder = top.zoyn.xkbot.api.permission.Holder.Group(childGroup),
                        req = req,
                        auditPrefix = "permission.group",
                        auditLogService = auditLogService,
                    )
                },
                // xkperm 没有 LP 的「主组」概念：取用户全局加入的组里权重最高的一个
                getUserPrimaryGroupAction = { qq ->
                    val weights = admin.groups().associate { it.name to it.weight }
                    admin.listParents(top.zoyn.xkbot.api.permission.Holder.User(qq), top.zoyn.xkbot.api.permission.PermScope.Global)
                        .mapNotNull { parent -> weights[parent.group]?.let { parent.group to it } }
                        .maxByOrNull { it.second }
                        ?.first
                        ?: "default"
                },
                createGroupAction = { req ->
                    groupActionResult(
                        auditLogService = auditLogService,
                        auditType = "permission.group.create",
                        auditTarget = "group=${req.name} display=${req.displayName ?: req.name} weight=${req.weight ?: 0}",
                    ) {
                        admin.createGroup(req.name, req.displayName ?: req.name, req.weight ?: 0)
                        "已创建权限组：${req.name}"
                    }
                },
                updateGroupAction = { name, req ->
                    groupActionResult(
                        auditLogService = auditLogService,
                        auditType = "permission.group.update",
                        auditTarget = "group=$name display=${req.displayName} weight=${req.weight}",
                    ) {
                        admin.updateGroup(name, req.displayName, req.weight)
                        "已更新权限组：$name"
                    }
                },
                deleteGroupAction = { name ->
                    groupActionResult(
                        auditLogService = auditLogService,
                        auditType = "permission.group.delete",
                        auditTarget = "group=$name",
                    ) {
                        admin.deleteGroup(name)
                        "已删除权限组：$name"
                    }
                },
                groupMembersAction = { name ->
                    admin.members(name).map { it.toDto() }
                },
                checkAction = { req ->
                    val role = when (req.role?.lowercase()) {
                        "owner" -> top.zoyn.xkbot.api.permission.GroupRole.OWNER
                        "admin" -> top.zoyn.xkbot.api.permission.GroupRole.ADMIN
                        else -> if (req.groupId != null) {
                            top.zoyn.xkbot.api.permission.GroupRole.MEMBER
                        } else {
                            top.zoyn.xkbot.api.permission.GroupRole.UNKNOWN
                        }
                    }
                    val trace = admin.explain(req.qq, req.groupId, role, req.node)
                    val fallback = permissionRegistry.defaultValue(trace.node) ?: false
                    top.zoyn.xkbot.web.service.CheckResultDto(
                        node = trace.node,
                        result = trace.result.name,
                        finalAllowed = when (trace.result) {
                            top.zoyn.xkbot.api.permission.Tristate.TRUE -> true
                            top.zoyn.xkbot.api.permission.Tristate.FALSE -> false
                            top.zoyn.xkbot.api.permission.Tristate.UNDEFINED -> fallback
                        },
                        superuser = trace.superuser,
                        decidedBy = trace.decidedBy?.toCandidateDto(),
                        candidates = trace.candidates.map { it.toCandidateDto() },
                    )
                },
            )
        }

        /** 组管理的统一包装：审计 `permission.group.<action>`，异常转 ok=false。 */
        private suspend fun groupActionResult(
            auditLogService: top.zoyn.xkbot.web.service.AuditLogService,
            auditType: String,
            auditTarget: String,
            block: suspend () -> String,
        ): top.zoyn.xkbot.web.service.PermissionActionResult {
            val result = try {
                top.zoyn.xkbot.web.service.PermissionActionResult(ok = true, message = block())
            } catch (t: top.zoyn.xkbot.api.permission.PermissionAdminException) {
                top.zoyn.xkbot.web.service.PermissionActionResult(false, t.message ?: "参数错误")
            } catch (t: Throwable) {
                logger.warn("Web {} 失败", auditType, t)
                top.zoyn.xkbot.web.service.PermissionActionResult(
                    ok = false,
                    message = "操作失败: ${t.message ?: t::class.simpleName}",
                )
            }
            auditLogService.record(
                source = "web",
                type = auditType,
                target = auditTarget,
                ok = result.ok,
                message = result.message,
            )
            return result
        }

        private fun top.zoyn.xkbot.api.permission.TraceHit.toCandidateDto():
            top.zoyn.xkbot.web.service.CheckCandidateDto =
            top.zoyn.xkbot.web.service.CheckCandidateDto(
                layer = layer.name,
                holder = holderLabel(holder),
                scope = when (val s = scope) {
                    top.zoyn.xkbot.api.permission.PermScope.Global -> "全局"
                    is top.zoyn.xkbot.api.permission.PermScope.QqGroup -> "群 ${s.groupId}"
                },
                pattern = pattern,
                value = value,
                distance = distance,
                via = via,
            )

        /** Web 端 `contexts` 键值 → 作用域：`qq-group` 命中即群作用域，其余按全局。 */
        private fun scopeOf(contexts: Map<String, String>): top.zoyn.xkbot.api.permission.PermScope {
            val groupId = contexts[top.zoyn.xkbot.api.permission.PermissionContextKeys.QQ_GROUP]
                ?.toLongOrNull()
            return if (groupId == null || groupId == 0L) {
                top.zoyn.xkbot.api.permission.PermScope.Global
            } else {
                top.zoyn.xkbot.api.permission.PermScope.QqGroup(groupId)
            }
        }

        private fun top.zoyn.xkbot.api.permission.PermScope.toContexts(): Map<String, String> = when (this) {
            top.zoyn.xkbot.api.permission.PermScope.Global -> emptyMap()
            is top.zoyn.xkbot.api.permission.PermScope.QqGroup ->
                mapOf(top.zoyn.xkbot.api.permission.PermissionContextKeys.QQ_GROUP to groupId.toString())
        }

        private fun holderLabel(holder: top.zoyn.xkbot.api.permission.Holder): String = when (holder) {
            is top.zoyn.xkbot.api.permission.Holder.User -> "qq=${holder.qq}"
            is top.zoyn.xkbot.api.permission.Holder.Group -> "group=${holder.name}"
        }

        private fun top.zoyn.xkbot.api.permission.NodeEntry.toDto(): top.zoyn.xkbot.web.service.NodeRowDto =
            top.zoyn.xkbot.web.service.NodeRowDto(
                key = node,
                value = value,
                contexts = scope.toContexts(),
                expiry = expiresAt,
            )

        private fun top.zoyn.xkbot.api.permission.ParentEntry.toDto(): top.zoyn.xkbot.web.service.InheritanceRowDto =
            top.zoyn.xkbot.web.service.InheritanceRowDto(
                groupName = group,
                value = true,
                contexts = scope.toContexts(),
                expiry = expiresAt,
            )

        private suspend fun setNodeWithAudit(
            admin: top.zoyn.xkbot.api.permission.PermissionAdmin,
            holder: top.zoyn.xkbot.api.permission.Holder,
            req: top.zoyn.xkbot.web.service.SetNodeRequest,
            auditPrefix: String,
            auditLogService: top.zoyn.xkbot.web.service.AuditLogService,
        ): top.zoyn.xkbot.web.service.PermissionActionResult {
            val scope = scopeOf(req.contexts)
            val value = parseTristate(req.value)
            val auditType = if (value == top.zoyn.xkbot.api.permission.Tristate.UNDEFINED) {
                "$auditPrefix.unset"
            } else {
                "$auditPrefix.set"
            }
            val target = "${holderLabel(holder)} node=${req.node}"
            val result = try {
                when (value) {
                    top.zoyn.xkbot.api.permission.Tristate.TRUE ->
                        admin.setNode(holder, req.node, true, scope, req.expiry)

                    top.zoyn.xkbot.api.permission.Tristate.FALSE ->
                        admin.setNode(holder, req.node, false, scope, req.expiry)

                    top.zoyn.xkbot.api.permission.Tristate.UNDEFINED ->
                        admin.unsetNode(holder, req.node, scope)
                }
                top.zoyn.xkbot.web.service.PermissionActionResult(
                    ok = true,
                    message = "已${actionVerb(value)}：$target",
                )
            } catch (t: top.zoyn.xkbot.api.permission.PermissionAdminException) {
                top.zoyn.xkbot.web.service.PermissionActionResult(false, t.message ?: "参数错误")
            } catch (t: Throwable) {
                logger.warn(
                    "Web setNode 失败 holder={} node={} value={}",
                    holderLabel(holder), req.node, req.value, t,
                )
                top.zoyn.xkbot.web.service.PermissionActionResult(
                    ok = false,
                    message = "操作失败: ${t.message ?: t::class.simpleName}",
                )
            }
            auditLogService.record(
                source = "web",
                type = auditType,
                target = "$target value=${req.value} ctx=${req.contexts}",
                ok = result.ok,
                message = result.message,
            )
            return result
        }

        private suspend fun setInheritanceWithAudit(
            admin: top.zoyn.xkbot.api.permission.PermissionAdmin,
            holder: top.zoyn.xkbot.api.permission.Holder,
            req: top.zoyn.xkbot.web.service.SetInheritanceRequest,
            auditPrefix: String,
            auditLogService: top.zoyn.xkbot.web.service.AuditLogService,
        ): top.zoyn.xkbot.web.service.PermissionActionResult {
            val scope = scopeOf(req.contexts)
            val auditType = if (req.add) "$auditPrefix.inherit.add" else "$auditPrefix.inherit.remove"
            val target = "${holderLabel(holder)} parent=${req.parent}"
            val result = try {
                if (req.add) {
                    admin.addParent(holder, req.parent, scope, req.expiry)
                } else {
                    admin.removeParent(holder, req.parent, scope)
                }
                top.zoyn.xkbot.web.service.PermissionActionResult(
                    ok = true,
                    message = if (req.add) "已加入父组：$target" else "已解除继承：$target",
                )
            } catch (t: top.zoyn.xkbot.api.permission.PermissionAdminException) {
                top.zoyn.xkbot.web.service.PermissionActionResult(false, t.message ?: "参数错误")
            } catch (t: Throwable) {
                logger.warn(
                    "Web setInheritance 失败 holder={} parent={} add={}",
                    holderLabel(holder), req.parent, req.add, t,
                )
                top.zoyn.xkbot.web.service.PermissionActionResult(
                    ok = false,
                    message = "操作失败: ${t.message ?: t::class.simpleName}",
                )
            }
            auditLogService.record(
                source = "web",
                type = auditType,
                target = "$target ctx=${req.contexts}",
                ok = result.ok,
                message = result.message,
            )
            return result
        }
        /** 把 Web 端 `"TRUE"/"FALSE"/"UNDEFINED"` 字符串解析为 framework Tristate。 */
        private fun parseTristate(s: String): top.zoyn.xkbot.api.permission.Tristate = when (s.uppercase()) {
            "TRUE" -> top.zoyn.xkbot.api.permission.Tristate.TRUE
            "FALSE" -> top.zoyn.xkbot.api.permission.Tristate.FALSE
            else -> top.zoyn.xkbot.api.permission.Tristate.UNDEFINED
        }

        private fun actionVerb(tristate: top.zoyn.xkbot.api.permission.Tristate): String = when (tristate) {
            top.zoyn.xkbot.api.permission.Tristate.TRUE -> "设为 TRUE"
            top.zoyn.xkbot.api.permission.Tristate.FALSE -> "设为 FALSE"
            top.zoyn.xkbot.api.permission.Tristate.UNDEFINED -> "取消设置"
        }

        private fun buildStatusText(): String {
            val now = System.currentTimeMillis()
            val uptimeMillis = now - startTime
            val uptimeStr = formatUptime(uptimeMillis)
            val startTimeStr = java.time.Instant.ofEpochMilli(startTime)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))

            // 权限服务
            val activeProvider = permissionManager.active()
            val permissionInfo = if (activeProvider != null && activeProvider.id != "noop") {
                "${activeProvider.displayName} v${VERSION}"
            } else {
                "Noop（未启用）"
            }

            // OneBot 连接信息
            val bots = context.bots.all()
            val onebotInfo = if (bots.isEmpty()) {
                "  (未登录)"
            } else {
                bots.joinToString("\n") { bot -> "  Bot ${bot.id} (${bot.platform})" }
            }

            // 插件列表
            val plugins = pluginManager?.loadedDescriptions().orEmpty()
            val pluginInfo = if (plugins.isEmpty()) {
                "  无"
            } else {
                plugins.joinToString("\n") { "  ${it.name} v${it.version}" }
            }

            // JVM 内存
            val heap = java.lang.management.ManagementFactory.getMemoryMXBean().heapMemoryUsage
            val nonHeap = java.lang.management.ManagementFactory.getMemoryMXBean().nonHeapMemoryUsage

            fun formatMB(bytes: Long): String {
                if (bytes < 0) return "N/A"
                return "%.1fM".format(bytes / 1048576.0)
            }

            // 命令统计
            val cmdStats = CommandStats.snapshot()
            val totalCmds = CommandStats.totalCount()

            return buildString {
                append("╭─── XkBot v${VERSION} ───╮\n")
                append("│ 启动: $startTimeStr\n")
                append("│ 运行: $uptimeStr\n")
                append("├─── 服务 ───\n")
                append("│ 权限: $permissionInfo\n")
                append("│ Bot:\n")
                append(onebotInfo.lines().joinToString("\n") { "│ $it" }).append('\n')
                append("├─── 插件 (${plugins.size}) ───\n")
                append(pluginInfo.lines().joinToString("\n") { "│ $it" }).append('\n')
                append("├─── 命令统计 (共 ${totalCmds} 次) ───\n")
                if (cmdStats.isEmpty()) {
                    append("│   暂无记录\n")
                } else {
                    for (entry in cmdStats.take(5)) {
                        append("│   /${entry.command}: ${entry.count} 次\n")
                    }
                    if (cmdStats.size > 5) {
                        append("│   ... 及其他 ${cmdStats.size - 5} 个命令\n")
                    }
                }
                append("├─── 框架性能 ───\n")
                val latency = CommandStats.latencySnapshot()
                if (latency != null) {
                    append("│ 派发延迟: 均 ${"%.1f".format(latency.avgMs)}ms | P95 ${"%.1f".format(latency.p95Ms)}ms | 峰 ${"%.1f".format(latency.maxMs)}ms (${latency.sampleCount}次采样)\n")
                } else {
                    append("│ 派发延迟: 暂无数据\n")
                }
                append("├─── 内存 ───\n")
                append("│ 堆:   ${formatMB(heap.used)} / ${formatMB(heap.max)}\n")
                append("│ 非堆: ${formatMB(nonHeap.used)} / ${formatMB(nonHeap.max)}\n")
                append("╰────────────╯")
            }
        }

        private fun formatUptime(millis: Long): String {
            val seconds = millis / 1000
            val days = seconds / 86400
            val hours = (seconds % 86400) / 3600
            val minutes = (seconds % 3600) / 60
            return buildString {
                if (days > 0) append("${days}天 ")
                if (hours > 0 || days > 0) append("${hours}时 ")
                append("${minutes}分")
            }
        }
    }

    private class NoopBotClient : top.zoyn.xkbot.api.bot.BotClient {
        private val logger = LoggerFactory.getLogger(NoopBotClient::class.java)
        override suspend fun sendPrivateMessage(userId: Long, message: top.zoyn.xkbot.api.message.Message) =
            top.zoyn.xkbot.api.bot.MessageReceipt().also { logger.warn("私聊消息未发送（无 Bot 连接）user={}", userId) }
        override suspend fun sendGroupMessage(groupId: Long, message: top.zoyn.xkbot.api.message.Message) =
            top.zoyn.xkbot.api.bot.MessageReceipt().also { logger.warn("群消息未发送（无 Bot 连接）group={}", groupId) }
    }
}
