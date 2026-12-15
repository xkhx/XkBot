package top.zoyn.xkbot.app.web

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.FriendRequestEvent
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.GroupRequestEvent
import top.zoyn.xkbot.api.event.PluginErrorEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.event.subscribe
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.command.CommandStats
import top.zoyn.xkbot.core.bot.BotRegistry
import top.zoyn.xkbot.plugin.JarPluginManager
import top.zoyn.xkbot.protocol.onebot.OneBotAdapter
import top.zoyn.xkbot.protocol.onebot.SendObserver
import top.zoyn.xkbot.web.event.EventHub
import top.zoyn.xkbot.web.event.PluginStateEvent
import top.zoyn.xkbot.web.event.RequestsChangedEvent
import top.zoyn.xkbot.web.overview.OverviewBot
import top.zoyn.xkbot.web.overview.OverviewEnv
import top.zoyn.xkbot.web.overview.OverviewService
import top.zoyn.xkbot.web.overview.OverviewSource
import top.zoyn.xkbot.web.overview.PermissionState
import top.zoyn.xkbot.web.overview.PluginFailureDto
import top.zoyn.xkbot.web.overview.PluginSummary
import top.zoyn.xkbot.web.service.AuditLogService
import top.zoyn.xkbot.web.service.BotProfileCache
import top.zoyn.xkbot.web.service.DeploymentStats
import top.zoyn.xkbot.web.service.MessageCounters
import top.zoyn.xkbot.web.service.PluginDto
import top.zoyn.xkbot.web.service.PluginErrorStats
import top.zoyn.xkbot.web.service.RequestIngest
import top.zoyn.xkbot.web.service.RequestService
import top.zoyn.xkbot.web.service.RequestStore
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource
import kotlin.time.Duration.Companion.seconds

/** 总览 `env` 段里来自配置的部分。 */
public data class OverviewEnvConfig(
    val version: String,
    val startedAt: Long,
    /** 配置的数据库驱动名；元数据读不到时用它兜底。 */
    val dbDriver: String = "",
    val publicUrl: String = "",
    val listen: String = "",
    val trustedProxies: List<String> = emptyList(),
    val clientIpHeader: String = "",
)

/**
 * Web 控制台 P3 后端的 app 侧组装（总览、消息计数、申请、插件状态事件）。
 *
 * BootstrapMain 只需：构造本对象（Runtime 字段）→ [start] 订阅事件总线 → 把 [onPresenceChanged] / [sendObserver]
 * 交给 OneBotAdapter → [attachAdapter] / [attachPluginManager] → Web 控制台启用时用 [overviewService] /
 * [requestService] / [pluginDtos] / [pluginFailures] 构造服务 → 关停时 [close]。
 *
 * 申请存储、消息计数在 Web 控制台未启用时也照常收集（都有上限，开销很小）。
 */
public class OverviewWiring(
    private val eventHub: EventHub,
    private val scope: CoroutineScope,
    private val scheduler: Scheduler,
    private val bots: BotRegistry,
    /** 数据目录（`data/`），用于磁盘剩余空间与目录大小。 */
    private val dataDir: Path = Paths.get("data"),
    private val logsDir: Path = Paths.get("logs"),
    private val clock: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(OverviewWiring::class.java)

    public val messageCounters: MessageCounters = MessageCounters(clock)
    public val pluginErrors: PluginErrorStats = PluginErrorStats(clock)
    public val profiles: BotProfileCache = BotProfileCache(clock)
    public val requestStore: RequestStore = RequestStore(clock = clock) { pending ->
        eventHub.publish("requests.changed", RequestsChangedEvent(pending))
    }
    private val ingest = RequestIngest(requestStore, profiles, scope)

    private val processStartedAt = clock()
    private val handles = mutableListOf<AutoCloseable>()

    /** 插件已注册的 Web 页面数（`PluginDto.pages`）；BootstrapMain 指向 [PluginWebWiring.pageCount]，默认 0。 */
    @Volatile public var pageCounter: (pluginId: String) -> Int = { 0 }

    @Volatile private var adapterProvider: () -> OneBotAdapter? = { null }

    /** 统一的 Bot 连接来源（含 OneBot 反向多会话与 QQ 官方 Bot）；null 时退回只看 OneBot。 */
    @Volatile private var botInfosProvider: (() -> List<top.zoyn.xkbot.web.service.BotInfo>)? = null
    @Volatile private var pluginManager: JarPluginManager? = null
    @Volatile private var overview: OverviewService? = null

    /** sessionLabel → 断开起始时间；连接正常时无条目。 */
    private val offlineSince = ConcurrentHashMap<String, Long>()
    /** 曾经连上过的 sessionLabel（从未连上的断开时间按进程启动时间算）。 */
    private val everConnected = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var dataDirBytes: Long = 0
    @Volatile private var logsDirBytes: Long = 0
    @Volatile private var dbLabel: String? = null

    /** 协议层发送观察者：成功计入发，失败（含 BotActionException / 超时）计入失败。 */
    public val sendObserver: SendObserver = SendObserver { selfId, _, ok ->
        if (selfId != 0L) messageCounters.recordOut(selfId, ok)
    }

    /** 交给 OneBotAdapter 的上下线回调：更新断开时间、上线时刷新 Bot 资料。 */
    public fun onPresenceChanged(selfId: Long, connected: Boolean, @Suppress("UNUSED_PARAMETER") sessionLabel: String) {
        updateOffline()
        if (connected) {
            val bot = bots.get(selfId) ?: return
            scope.launch { profiles.refresh(selfId, bot.client) }
        }
    }

    public fun attachAdapter(provider: () -> OneBotAdapter?) {
        adapterProvider = provider
    }

    /**
     * 绑定统一的 Bot 连接聚合器（[top.zoyn.xkbot.app.web.BotInfoAggregator]）。
     *
     * 总览与 `/api/bots` 用同一份数据，避免出现「/bots 有 QQ 官方 Bot、总览没有」这种偏差。
     * 未绑定时退回只看 OneBot 适配器的旧行为（测试与旧装配仍可用）。
     */
    public fun attachBotInfos(provider: () -> List<top.zoyn.xkbot.web.service.BotInfo>) {
        botInfosProvider = provider
    }

    /** 绑定插件管理器并把状态变化接到 `plugin.state`。应在 `loadAll()` 之前调用。 */
    public fun attachPluginManager(pm: JarPluginManager) {
        pluginManager = pm
        handles += pm.addStateListener { id, state, version ->
            eventHub.publish("plugin.state", PluginStateEvent(id = id, state = state.wire, version = version))
        }
    }

    /**
     * 订阅事件总线（消息收计数、插件异常、好友 / 加群申请）并启动后台维护任务。
     * 应在协议层连接启动前调用，避免漏掉早到的申请事件。
     */
    public fun start(eventBus: EventBus) {
        fun track(reg: top.zoyn.xkbot.api.event.ListenerRegistration) {
            handles += AutoCloseable { reg.unregister() }
        }
        // 计数监听用最低优先级，不影响业务监听器顺序
        track(eventBus.subscribe<GroupMessageEvent>(EventPriority.LOWEST, receiveCancelled = true) { messageCounters.recordIn(it.bot.id) })
        track(eventBus.subscribe<PrivateMessageEvent>(EventPriority.LOWEST, receiveCancelled = true) { messageCounters.recordIn(it.bot.id) })
        track(eventBus.subscribe<PluginErrorEvent>(EventPriority.LOWEST, receiveCancelled = true) { pluginErrors.record(it.pluginId, it.timestamp) })
        track(eventBus.subscribe<FriendRequestEvent>(EventPriority.LOWEST, receiveCancelled = true) { ingest.onFriendRequest(it) })
        track(eventBus.subscribe<GroupRequestEvent>(EventPriority.LOWEST, receiveCancelled = true) { ingest.onGroupRequest(it) })

        // 30 秒：派发延迟采样、清理过期申请、断开时间、Bot 资料（超过 10 分钟的刷新）
        val fast = scheduler.repeat(5.seconds, 30.seconds) { tick() }
        handles += AutoCloseable { fast.cancel() }
        // 60 秒：data/ 与 logs/ 目录大小、数据库版本（不在请求路径上遍历目录）
        val slow = scheduler.repeat(1.seconds, 60.seconds) { refreshEnvCaches() }
        handles += AutoCloseable { slow.cancel() }
    }

    private suspend fun tick() {
        runCatching { overview?.tick() ?: requestStore.purgeExpired() }
        runCatching { updateOffline() }
        for (bot in bots.all()) {
            if (profiles.isStale(bot.id)) runCatching { profiles.refresh(bot.id, bot.client) }
        }
    }

    /** 按连接快照维护 sessionLabel → 断开起始时间。 */
    private fun updateOffline() {
        // 优先用统一聚合源（含 QQ 官方 Bot），否则退回只看 OneBot 适配器
        val states: List<Pair<String, Boolean>> = botInfosProvider?.invoke()
            ?.map { it.sessionLabel to it.connected }
            ?: adapterProvider()?.connectionInfos().orEmpty().map { it.sessionLabel to it.isConnected }
        val now = clock()
        for ((label, connected) in states) {
            if (connected) {
                everConnected += label
                offlineSince.remove(label)
            } else {
                offlineSince.putIfAbsent(label, if (label in everConnected) now else processStartedAt)
            }
        }
        offlineSince.keys.retainAll(states.map { it.first }.toSet())
    }

    private suspend fun refreshEnvCaches() {
        withContext(Dispatchers.IO) {
            dataDirBytes = dirSize(dataDir)
            logsDirBytes = dirSize(logsDir)
            if (dbLabel == null) {
                dataSource?.let { ds ->
                    dbLabel = runCatching {
                        ds.connection.use { c ->
                            val md = c.metaData
                            "${md.databaseProductName} ${md.databaseProductVersion.substringBefore(' ')}".trim()
                        }
                    }.getOrNull()
                }
            }
        }
    }

    private fun dirSize(dir: Path): Long = runCatching {
        if (!Files.isDirectory(dir)) return@runCatching 0L
        Files.walk(dir).use { s ->
            s.filter { Files.isRegularFile(it) }.mapToLong { runCatching { Files.size(it) }.getOrDefault(0L) }.sum()
        }
    }.getOrDefault(0L)

    // ======================== 数据输出 ========================

    @Volatile private var dataSource: DataSource? = null

    /** 总览 Bot 列表：每个物理连接（反向按会话展开）一条，合并资料缓存、当日计数、心跳与断开时间。 */
    public fun overviewBots(): List<OverviewBot> {
        updateOffline()
        val unified = botInfosProvider?.invoke().orEmpty()
        if (unified.isNotEmpty()) {
            return unified.map { i ->
                botDto(
                    id = i.id,
                    connected = i.connected,
                    label = i.sessionLabel,
                    type = i.connectionType,
                    canReconnect = i.canReconnect,
                    heartbeat = i.lastHeartbeatAgoMs?.let { clock() - it } ?: 0,
                    role = i.role,
                    listenerLabel = i.listenerLabel,
                    profileId = i.profileId,
                    remoteAddress = i.remoteAddress,
                )
            }
        }

        val infos = adapterProvider()?.connectionInfos().orEmpty()
        if (infos.isEmpty()) {
            return bots.all().map { b -> botDto(b.id, connected = true, label = "", type = "", canReconnect = false, heartbeat = 0) }
        }
        return infos.map { i ->
            botDto(
                id = i.botId ?: 0L,
                connected = i.isConnected,
                label = i.sessionLabel,
                type = i.connectionType.name.lowercase(),
                canReconnect = i.canReconnect,
                heartbeat = i.lastHeartbeatAtMs,
                role = i.role,
                listenerLabel = i.listenerLabel,
                profileId = i.profileId,
                remoteAddress = i.remoteAddress,
            )
        }
    }

    private fun botDto(
        id: Long,
        connected: Boolean,
        label: String,
        type: String,
        canReconnect: Boolean,
        heartbeat: Long,
        role: String = "connection",
        listenerLabel: String? = null,
        profileId: String? = null,
        remoteAddress: String? = null,
    ): OverviewBot {
        val p = if (id != 0L) profiles.get(id) else null
        val c = if (id != 0L) messageCounters.snapshot(id) else MessageCounters.Counts()
        return OverviewBot(
            selfId = id,
            nickname = p?.nickname.orEmpty(),
            connected = connected,
            sessionLabel = label,
            connectionType = type,
            canReconnect = canReconnect,
            app = p?.app.orEmpty(),
            appVersion = p?.appVersion.orEmpty(),
            protocolVersion = p?.protocolVersion.orEmpty(),
            friendCount = p?.friendCount ?: 0,
            groupCount = p?.groupCount ?: 0,
            lastHeartbeatAt = heartbeat,
            offlineSince = if (connected) null else offlineSince[label],
            messagesIn = c.messagesIn,
            messagesOut = c.messagesOut,
            messagesFailed = c.messagesFailed,
            role = role,
            listenerLabel = listenerLabel,
            profileId = profileId,
            remoteAddress = remoteAddress,
        )
    }

    /** 每个 jar 最近一次加载失败（`GET /api/plugins/failures`、总览 `plugins.loadFailed`）。 */
    public fun pluginFailures(): List<PluginFailureDto> =
        pluginManager?.loadFailures().orEmpty().map { PluginFailureDto(it.id, it.file, it.reason, it.at) }

    public fun pluginSummary(): PluginSummary {
        val pm = pluginManager ?: return PluginSummary()
        val loaded = pm.loadedDescriptions()
        val failures = pluginFailures()
        val failedFiles = failures.map { it.file }.toSet()
        val loadedIds = loaded.map { it.id }.toSet()
        val enabled = loaded.count { pm.loadedFile(it.id) !in failedFiles }
        val total = pm.availableJars().size.coerceAtLeast(loaded.size)
        return PluginSummary(enabled = enabled, total = total, loadFailed = failures, loadedIds = loadedIds)
    }

    /**
     * `GET /api/plugins` 列表（API-CONTRACT §6）：已加载插件在前（加载顺序），之后是 `plugins/` 里未加载的 jar。
     * 已加载但启用失败的插件 state = `failed`。
     */
    public fun pluginDtos(): List<PluginDto> {
        val pm = pluginManager ?: return emptyList()
        val failuresByFile = pm.loadFailures().associateBy { it.file }
        val loaded = pm.loadedDescriptions().map { d ->
            val file = pm.loadedFile(d.id).orEmpty()
            val failure = failuresByFile[file]
            PluginDto(
                id = d.id, name = d.name, version = d.version, description = d.description,
                authors = d.authors, depends = d.depends, softDepends = d.softDepends,
                permissions = d.permissions.map { it.node },
                state = if (failure != null) "failed" else "enabled",
                file = file,
                commands = pm.commandNames(d.id),
                resources = pm.resourceCounts(d.id),
                pages = runCatching { pageCounter(d.id) }.getOrDefault(0),
                error = failure?.reason,
                hasConfig = runCatching { !pm.configBindings(d.id).isNullOrEmpty() }.getOrDefault(false),
            )
        }
        val loadedIds = loaded.map { it.id }.toSet()
        val others = pm.availableJars().filter { !it.loaded }.mapNotNull { jar ->
            val d = jar.description
            val id = d?.id ?: jar.file.removeSuffix(".jar")
            if (id in loadedIds) return@mapNotNull null
            val failure = failuresByFile[jar.file]
            PluginDto(
                id = id, name = d?.name ?: id, version = d?.version.orEmpty(), description = d?.description.orEmpty(),
                authors = d?.authors.orEmpty(), depends = d?.depends.orEmpty(), softDepends = d?.softDepends.orEmpty(),
                permissions = d?.permissions.orEmpty().map { it.node },
                state = if (failure != null) "failed" else "unloaded",
                file = jar.file,
                error = failure?.reason,
            )
        }
        return loaded + others
    }

    // ======================== 服务构造 ========================

    /** 申请处理服务（`/api/requests`）。 */
    public fun requestService(audit: AuditLogService): RequestService =
        RequestService(requestStore, { id -> bots.get(id)?.client }, audit)

    /**
     * 构造总览服务。之后 30 秒的维护任务会顺带调用它的 [OverviewService.tick]。
     *
     * @param permission 权限后端状态（配置的 provider、实际激活的 provider、是否支持 Web 管理）
     * @param dataSource 主数据源：读数据库产品名 / 版本；是 HikariDataSource 时读连接池活跃数与上限
     */
    public fun overviewService(
        env: OverviewEnvConfig,
        deploymentStats: DeploymentStats?,
        dataSource: DataSource?,
        permission: () -> PermissionState,
    ): OverviewService {
        this.dataSource = dataSource
        val source = object : OverviewSource {
            override fun bots(): List<OverviewBot> = overviewBots()
            override fun plugins(): PluginSummary = pluginSummary()
            override fun permission(): PermissionState = permission()
            override fun diskFreeBytes(): Long? = runCatching {
                Files.getFileStore(dataDir.toAbsolutePath()).usableSpace
            }.getOrNull()
            override fun env(): OverviewEnv {
                val pool = (dataSource as? com.zaxxer.hikari.HikariDataSource)?.let { ds ->
                    runCatching { ds.hikariPoolMXBean?.activeConnections to ds.maximumPoolSize }.getOrNull()
                }
                val rt = Runtime.version()
                return OverviewEnv(
                    version = env.version,
                    kotlin = KotlinVersion.CURRENT.toString(),
                    jdk = "${System.getProperty("java.vendor").orEmpty()} $rt".trim(),
                    os = "${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")})",
                    cpuCores = Runtime.getRuntime().availableProcessors(),
                    startedAt = env.startedAt,
                    db = dbLabel ?: env.dbDriver,
                    poolActive = pool?.first ?: 0,
                    poolMax = pool?.second ?: 0,
                    dataDirMb = dataDirBytes / (1024 * 1024),
                    logsDirMb = logsDirBytes / (1024 * 1024),
                    publicUrl = env.publicUrl,
                    listen = env.listen,
                    trustedProxies = env.trustedProxies,
                    clientIpHeader = env.clientIpHeader,
                )
            }
        }
        val svc = OverviewService(
            source = source,
            deploymentStats = deploymentStats,
            pluginErrors = pluginErrors,
            requestStore = requestStore,
            // 活动计数用命令总次数：样本窗口固定 1000 条，样本数到顶后不再变化
            latencyProvider = { CommandStats.latencySnapshot()?.p95Ms to CommandStats.totalCount() },
            clock = clock,
        )
        overview = svc
        scope.launch { refreshEnvCaches() }
        return svc
    }

    override fun close() {
        handles.asReversed().forEach { runCatching { it.close() } }
        handles.clear()
        overview = null
    }
}
