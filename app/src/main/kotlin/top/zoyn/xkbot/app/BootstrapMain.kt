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

    /** 框架版本号。LP / 日志 / 插件 API 等多处引用。 */
    public const val VERSION: String = "1.2.0"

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
                    service.record(source = source, type = type, target = target, ok = ok, message = message)
                }
            },
            menuRenderer = menuRenderer,
            useImageMenu = { config.help.render.equals("image", ignoreCase = true) },
        )
        private val configLoader = HopliteConfigLoader()
        private val configSerializer = HoconConfigSerializer()
        private var configWatchService: ConfigWatchService? = null
        private var oneBotAdapter: OneBotAdapter? = null
        private var pluginManager: JarPluginManager? = null
        private var messageDispatcher: MessageDispatcher? = null
        private var consoleReader: ConsoleCommandReader? = null
        private var jlineReader: JLineConsoleReader? = null
        private var pluginCommandHandle: AutoCloseable? = null
        private var statusCommandHandle: AutoCloseable? = null
        private var lpCommandHandle: AutoCloseable? = null
        private var webCommandHandle: AutoCloseable? = null
        private var webConsoleServer: top.zoyn.xkbot.web.WebConsoleServer? = null
        /** Web 控制台 IP 白名单存储；webConsole 启用时构造，供 /web 命令操作。 */
        private var ipAllowStore: top.zoyn.xkbot.web.auth.IpAllowStore? = null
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

            // 3. 权限: 注册 LP 占位 + ServiceLoader 发现 + 激活
            permissionManager.register(top.zoyn.xkbot.permission.luckperms.LuckPermsPermissionProvider())
            permissionManager.discoverFromServiceLoader(this.javaClass.classLoader)
            val providerId = config.permission.provider
            if (providerId == "noop") {
                logger.warn(
                    "权限提供者为 noop: 所有需要权限的命令仅依据声明的默认值生效，" +
                        "且无法 setPermission；生产环境请把 permission.provider 切换到 luckperms " +
                        "或注册自定义 provider"
                )
            }
            try {
                // 提前从注册中心查 provider 实例，拿到正确的 logTag（LP -> "LuckPerms"，
                // 兜底是 id 首字母大写）。activate 之前 logger 已创建，符合"启动期日志格式
                // 一开始就稳定"的预期。
                val providerLogTag = permissionManager.list().firstOrNull { it.id == providerId }?.logTag
                    ?: providerId.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
                val env = DefaultProviderEnv(
                    dataDirectory = Paths.get("data"),
                    configSnapshot = mapOf(
                        "storageMethod" to config.permission.luckperms.storageMethod,
                        "autoDownloadDeps" to config.permission.luckperms.autoDownloadDeps,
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
                // LP attach 抛 IllegalStateException 多半是 framework/ 里没 LP common.jar——
                // 给新手一条具体的修复指引，免得对着冷冰冰的报错抓瞎。
                if (providerId == "luckperms" && t is IllegalStateException) {
                    logger.error(
                        "LuckPerms 启用步骤: (1) 在主仓执行 git submodule update --init " +
                            "(2) 跑 scripts/setup-luckperms.cmd（Windows）或 bash scripts/setup-luckperms.sh（Unix）" +
                            "把 LP 三个 jar 发到 ~/.m2 (3) 重跑 gradlew assembleRuntime " +
                            "(4) 重启 run-xkbot；详见 docs/luckperms-setup.md。"
                    )
                }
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

            // 3.5 注册 /lp 命令到框架 dispatcher（仅当 LP 成功 attach）
            val activeProvider = permissionManager.active()
            if (activeProvider is top.zoyn.xkbot.permission.luckperms.LuckPermsPermissionProvider) {
                val lpRuntimeLogger = LoggerFactory.getLogger("LuckPerms.Runtime")
                val handler = activeProvider.createCommandHandler(permissionManager.service)
                if (handler != null) {
                    lpCommandHandle = handler.registerOn(commandRegistry)
                    lpRuntimeLogger.info("LuckPerms /lp 命令已注册到 framework dispatcher")
                } else {
                    lpRuntimeLogger.warn("LuckPerms 未成功 attach（runtime=null），/lp 命令未注册；权限查询将退化到 noop")
                }
            }

            // 4. 命令系统: 监听消息事件
            messageDispatcher = MessageDispatcher(
                eventBus = context.eventBus,
                commands = commandRegistry,
                permissionService = permissionManager.service,
                prefixes = config.command.prefixes,
                insufficientMessage = config.permission.insufficientMessage,
            ).also { it.start() }

            // 5. 协议层: 按配置启动正向 WS / 反向 WS
            val onebot = config.protocol.onebot
            if (onebot.forwardWs.enabled || onebot.reverseWs.enabled) {
                val adapter = OneBotAdapter(
                    eventBus = context.eventBus,
                    parentScope = context.scope,
                    botRegistry = context.bots,
                )
                // 发送限流（按账号独立的令牌桶；仅作用于 send_* 类动作）
                val rateLimit = SendRateLimitOptions(
                    enabled = onebot.sendRateLimit.enabled,
                    perSecond = onebot.sendRateLimit.perSecond,
                    burst = onebot.sendRateLimit.burst,
                )
                if (onebot.forwardWs.enabled) {
                    adapter.addForwardWs(
                        url = onebot.forwardWs.url,
                        accessToken = onebot.forwardWs.accessToken,
                        rateLimit = rateLimit,
                    )
                }
                if (onebot.reverseWs.enabled) {
                    adapter.addReverseWs(
                        host = onebot.reverseWs.host,
                        port = onebot.reverseWs.port,
                        path = onebot.reverseWs.path,
                        accessToken = onebot.reverseWs.accessToken,
                        rateLimit = rateLimit,
                    )
                }
                adapter.start()
                oneBotAdapter = adapter
            } else {
                logger.warn("OneBot 正向 / 反向 WebSocket 都未启用，框架不会与上游交互")
            }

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
            ).also {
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
                    buildBotInfos(oneBotAdapter, context.bots.all())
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
                        val adapter = oneBotAdapter
                        val result = if (adapter == null) {
                            top.zoyn.xkbot.web.service.BotReconnectResult(false, "OneBot 适配器未启用")
                        } else {
                            val r = adapter.reconnect(label)
                            top.zoyn.xkbot.web.service.BotReconnectResult(
                                ok = r is top.zoyn.xkbot.protocol.onebot.ReconnectResult.Success,
                                message = formatReconnectResult(label, r),
                            )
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
                )
                val pluginService = top.zoyn.xkbot.web.service.PluginService(
                    provider = {
                        pluginManager?.loadedDescriptions()?.map { d ->
                            top.zoyn.xkbot.web.service.PluginDto(
                                id = d.id,
                                name = d.name,
                                version = d.version,
                                description = d.description,
                                authors = d.authors,
                                depends = d.depends,
                                softDepends = d.softDepends,
                                permissions = d.permissions.map { it.node },
                            )
                        }.orEmpty()
                    },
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
                            top.zoyn.xkbot.web.service.CooldownRuleDto(
                                name = rule.name,
                                activeEntries = rule.activeEntries.map { e ->
                                    top.zoyn.xkbot.web.service.CooldownEntryDto(
                                        keyEncoded = e.keyEncoded,
                                        remainMillis = e.remainMillis,
                                    )
                                },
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
                val luckPermsService = buildLuckPermsService(auditLogService)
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
                    luckPermsService = luckPermsService,
                    ipAllowStore = allowStore,
                    auditPersistence = auditPersistence,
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
            commandRegistry.register(
                ConsoleBuiltinCommands.perms(
                    allPermissions = { permissionRegistry.all() },
                    checkPermission = { userId, node ->
                        permissionManager.service.hasPermission(
                            top.zoyn.xkbot.api.permission.UserSubject(userId), node
                        )
                    },
                )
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
            lpCommandHandle?.runCatching { close() }
            webCommandHandle?.runCatching { close() }
            pluginManager?.disableAll()
            configWatchService?.runCatching { close() }
            oneBotAdapter?.stop()
            // 等所有未刷盘的冷却快照写入完成；超时不再等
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
            val first = context.bots.firstOrNull()?.client
            if (first != null) return first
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

        /**
         * 把 [top.zoyn.xkbot.protocol.onebot.OneBotAdapter.connectionInfos] 与 [BotRegistry.all]
         * 关联，输出供 Web 控制台使用的 [top.zoyn.xkbot.web.service.BotInfo] 列表。
         *
         * 关联策略：用 `botId` 做 key 把已注册 [Bot.platform] 拼回去；找不到时 platform 用空字符串
         * （连接尚未握手 / 已断开仍保留时常见）。
         */
        private fun buildBotInfos(
            adapter: top.zoyn.xkbot.protocol.onebot.OneBotAdapter?,
            registeredBots: List<top.zoyn.xkbot.api.bot.Bot>,
        ): List<top.zoyn.xkbot.web.service.BotInfo> {
            val infos = adapter?.connectionInfos().orEmpty()
            if (infos.isEmpty()) {
                // OneBot 适配器禁用时退回旧行为：仅展示已注册的 bot，不带连接维度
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
            return infos.map { info ->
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
         * 仅当激活的 provider 是 [top.zoyn.xkbot.permission.luckperms.LuckPermsPermissionProvider]
         * 时挂载完整 lambda；否则只暴露 status（available=false），写操作走 service 兜底返回失败。
         *
         * 写操作（setUserNode / setGroupNode）会埋审计：`permission.user.<set|unset>` /
         * `permission.group.<set|unset>`。
         */
        private fun buildLuckPermsService(
            auditLogService: top.zoyn.xkbot.web.service.AuditLogService,
        ): top.zoyn.xkbot.web.service.LuckPermsService {
            val active = permissionManager.active()
            val lp = active as? top.zoyn.xkbot.permission.luckperms.LuckPermsPermissionProvider

            val statusProvider = {
                top.zoyn.xkbot.web.service.PermissionStatusDto(
                    provider = active?.id ?: "noop",
                    available = lp != null,
                )
            }

            if (lp == null) {
                return top.zoyn.xkbot.web.service.LuckPermsService(statusProvider = statusProvider)
            }

            return top.zoyn.xkbot.web.service.LuckPermsService(
                statusProvider = statusProvider,
                listUserNodesAction = { qq ->
                    lp.listUserNodes(top.zoyn.xkbot.api.permission.UserSubject(qq))
                        .map { row -> nodeRowToDto(row) }
                },
                listGroupsAction = {
                    lp.groups().map { g ->
                        top.zoyn.xkbot.web.service.PermissionGroupDto(
                            name = g.name, displayName = g.displayName, weight = g.weight,
                        )
                    }
                },
                listGroupNodesAction = { name ->
                    lp.listGroupNodes(name).map { row -> nodeRowToDto(row) }
                },
                setUserNodeAction = { qq, req ->
                    val tristate = parseTristate(req.value)
                    val auditType = if (tristate == top.zoyn.xkbot.api.permission.Tristate.UNDEFINED) {
                        "permission.user.unset"
                    } else {
                        "permission.user.set"
                    }
                    val target = "qq=$qq node=${req.node}"
                    val result = try {
                        lp.setNode(
                            top.zoyn.xkbot.api.permission.UserSubject(qq),
                            req.node,
                            tristate,
                            top.zoyn.xkbot.api.permission.ContextSet(req.contexts.entries.map { it.key to it.value }.toSet()),
                        )
                        top.zoyn.xkbot.web.service.PermissionActionResult(
                            ok = true,
                            message = "已${actionVerb(tristate)}：$target",
                        )
                    } catch (t: Throwable) {
                        logger.warn("Web setUserNode 失败 qq={} node={} value={}", qq, req.node, req.value, t)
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
                    result
                },
                setGroupNodeAction = { groupName, req ->
                    val tristate = parseTristate(req.value)
                    val auditType = if (tristate == top.zoyn.xkbot.api.permission.Tristate.UNDEFINED) {
                        "permission.group.unset"
                    } else {
                        "permission.group.set"
                    }
                    val target = "group=$groupName node=${req.node}"
                    val result = try {
                        lp.setGroupNode(
                            groupName,
                            req.node,
                            tristate,
                            top.zoyn.xkbot.api.permission.ContextSet(req.contexts.entries.map { it.key to it.value }.toSet()),
                        )
                        top.zoyn.xkbot.web.service.PermissionActionResult(
                            ok = true,
                            message = "已${actionVerb(tristate)}：$target",
                        )
                    } catch (t: IllegalArgumentException) {
                        top.zoyn.xkbot.web.service.PermissionActionResult(false, t.message ?: "找不到组")
                    } catch (t: Throwable) {
                        logger.warn("Web setGroupNode 失败 group={} node={} value={}", groupName, req.node, req.value, t)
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
                    result
                },
                listUserInheritanceAction = { qq ->
                    lp.listUserInheritance(top.zoyn.xkbot.api.permission.UserSubject(qq))
                        .map { row -> inheritanceRowToDto(row) }
                },
                listGroupInheritanceAction = { groupName ->
                    lp.listGroupInheritance(groupName).map { row -> inheritanceRowToDto(row) }
                },
                setUserInheritanceAction = { qq, req ->
                    val auditType = if (req.add) "permission.user.inherit.add" else "permission.user.inherit.remove"
                    val target = "qq=$qq parent=${req.parent}"
                    val result = try {
                        lp.setUserInheritance(
                            top.zoyn.xkbot.api.permission.UserSubject(qq),
                            req.parent,
                            req.add,
                            top.zoyn.xkbot.api.permission.ContextSet(req.contexts.entries.map { it.key to it.value }.toSet()),
                        )
                        top.zoyn.xkbot.web.service.PermissionActionResult(
                            ok = true,
                            message = if (req.add) "已加入父组：$target" else "已解除继承：$target",
                        )
                    } catch (t: IllegalArgumentException) {
                        top.zoyn.xkbot.web.service.PermissionActionResult(false, t.message ?: "参数错误")
                    } catch (t: Throwable) {
                        logger.warn("Web setUserInheritance 失败 qq={} parent={} add={}", qq, req.parent, req.add, t)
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
                    result
                },
                setGroupInheritanceAction = { childGroup, req ->
                    val auditType = if (req.add) "permission.group.inherit.add" else "permission.group.inherit.remove"
                    val target = "child=$childGroup parent=${req.parent}"
                    val result = try {
                        lp.setGroupInheritance(
                            childGroup,
                            req.parent,
                            req.add,
                            top.zoyn.xkbot.api.permission.ContextSet(req.contexts.entries.map { it.key to it.value }.toSet()),
                        )
                        top.zoyn.xkbot.web.service.PermissionActionResult(
                            ok = true,
                            message = if (req.add) "已加入父组：$target" else "已解除继承：$target",
                        )
                    } catch (t: IllegalArgumentException) {
                        top.zoyn.xkbot.web.service.PermissionActionResult(false, t.message ?: "参数错误")
                    } catch (t: Throwable) {
                        logger.warn("Web setGroupInheritance 失败 child={} parent={} add={}", childGroup, req.parent, req.add, t)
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
                    result
                },
            )
        }

        private fun nodeRowToDto(
            row: top.zoyn.xkbot.permission.luckperms.NodeRow,
        ): top.zoyn.xkbot.web.service.NodeRowDto =
            top.zoyn.xkbot.web.service.NodeRowDto(
                key = row.key, value = row.value, contexts = row.contexts,
            )

        private fun inheritanceRowToDto(
            row: top.zoyn.xkbot.permission.luckperms.InheritanceRow,
        ): top.zoyn.xkbot.web.service.InheritanceRowDto =
            top.zoyn.xkbot.web.service.InheritanceRowDto(
                groupName = row.groupName, value = row.value, contexts = row.contexts,
            )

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
