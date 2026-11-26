package top.zoyn.xkbot.web.overview

import top.zoyn.xkbot.web.service.DeploymentStats
import top.zoyn.xkbot.web.service.LogLevelStats
import top.zoyn.xkbot.web.service.PluginErrorStats
import top.zoyn.xkbot.web.service.RequestStore
import top.zoyn.xkbot.web.service.SecurityStats
import java.lang.management.ManagementFactory

/** 插件段数据（由 app 侧从 JarPluginManager 汇总）。 */
public data class PluginSummary(
    val enabled: Int = 0,
    val total: Int = 0,
    val loadFailed: List<PluginFailureDto> = emptyList(),
    val loadedIds: Set<String> = emptySet(),
)

/**
 * 总览数据来源。web-console 不依赖 OneBot / 插件加载器 / 存储实现，这些数据由 app 侧实现本接口提供。
 *
 * 所有方法都应快速返回（只读缓存，不做网络 / 磁盘遍历）；抛出的异常由 [OverviewService] 吞掉并用默认值代替。
 */
public interface OverviewSource {
    /** Bot 列表（含昵称、协议端版本、好友 / 群数、当日消息计数）。 */
    public fun bots(): List<OverviewBot> = emptyList()

    public fun plugins(): PluginSummary = PluginSummary()

    /** 运行环境（版本、JDK、数据库、目录大小等）。 */
    public fun env(): OverviewEnv = OverviewEnv()

    /** 数据目录所在盘可用空间（字节）；拿不到为 null。 */
    public fun diskFreeBytes(): Long? = null

    /** 权限后端状态；null 时由 [OverviewService] 用 provider 的 status 兜底。 */
    public fun permission(): PermissionState? = null

    public companion object {
        public val EMPTY: OverviewSource = object : OverviewSource {}
    }
}

/**
 * 派发延迟持续超标判断（「命令派发变慢」规则的输入）。
 *
 * 数据来源是 `CommandStats.latencySnapshot()`：最近 1000 次派发的耗时样本（不带时间戳）。
 * 近似做法：每次 [sample] 读一次 P95，首次超过阈值时记下 [slowSince]，回落即清除；
 * 规则在 `now - slowSince ≥ 5 分钟` 时触发。若 [IDLE_RESET_MS] 内没有新派发（[activity] 不变），
 * 样本窗口已陈旧，同样清除，避免一次突发慢请求后长时间误报。
 */
public class LatencyWatch(
    private val thresholdMs: Double = OverviewThresholds.DISPATCH_P95_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Volatile public var lastP95: Double? = null
        private set
    @Volatile public var slowSince: Long? = null
        private set
    private var lastActivity: Long = -1
    private var lastActivityAt: Long = 0

    /**
     * @param p95Ms 当前样本窗口的 P95；无数据为 null
     * @param activity 单调递增的活动计数（如样本总数 / 命令总次数），用于判断窗口是否陈旧
     */
    @Synchronized
    public fun sample(p95Ms: Double?, activity: Long) {
        val now = clock()
        if (activity != lastActivity) {
            lastActivity = activity
            lastActivityAt = now
        }
        lastP95 = p95Ms
        val stale = now - lastActivityAt > IDLE_RESET_MS
        if (p95Ms == null || p95Ms <= thresholdMs || stale) {
            slowSince = null
        } else if (slowSince == null) {
            slowSince = now
        }
    }

    public companion object {
        public const val IDLE_RESET_MS: Long = 10 * 60_000L
    }
}

/**
 * 总览聚合服务（`GET /api/overview`）。
 *
 * 自身持有的统计：安全事件（[securityStats]）、派发延迟（[latencyWatch]）；其余来自注入的组件与 [source]。
 * 建议由调用方定时调用 [tick]（如每 30 秒）：采样派发延迟、清理过期申请；不调用时 [snapshot] 也会顺带采样。
 */
public class OverviewService(
    private val source: OverviewSource = OverviewSource.EMPTY,
    public val securityStats: SecurityStats = SecurityStats(),
    private val deploymentStats: DeploymentStats? = null,
    private val logStats: LogLevelStats = LogLevelStats.instance,
    private val pluginErrors: PluginErrorStats? = null,
    private val requestStore: RequestStore? = null,
    /** 派发延迟：(P95 毫秒或 null, 活动计数)。 */
    private val latencyProvider: () -> Pair<Double?, Long> = { null to 0L },
    /** 权限后端兜底（[OverviewSource.permission] 返回 null 时使用）。 */
    private val permissionFallback: () -> PermissionState = { PermissionState() },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    public val latencyWatch: LatencyWatch = LatencyWatch(clock = clock)

    /** 定时维护：采样派发延迟、清理过期申请。 */
    public fun tick() {
        sampleLatency()
        requestStore?.purgeExpired()
    }

    private fun sampleLatency() {
        val (p95, activity) = runCatching(latencyProvider).getOrDefault(null to 0L)
        latencyWatch.sample(p95, activity)
    }

    /** 「知道了」：返回确认时间。 */
    public fun ackSecurity(): Long = securityStats.ack()

    public fun snapshot(): OverviewDto {
        sampleLatency()
        val now = clock()
        val bots = safe(emptyList()) { source.bots() }
        val plugins = safe(PluginSummary()) { source.plugins() }
        val env = safe(OverviewEnv()) { source.env() }.let {
            if (it.proxyChain.isNotEmpty()) it else it.copy(proxyChain = accessChainOf(it.publicUrl, it.trustedProxies, it.listen))
        }
        val diskFree = safe(null) { source.diskFreeBytes() }
        val permission = safe(null) { source.permission() } ?: safe(PermissionState()) { permissionFallback() }
        val res = ResourceSampler.sample()
        val deploy = deploymentStats?.snapshot()
        val security = OverviewSecurity(
            authFail24h = securityStats.authFail24h,
            bans24h = securityStats.bans24h,
            lastEventAt = securityStats.lastEventAt,
            ackAt = securityStats.ackAt,
            plainHttp24h = deploy?.plainHttp24h ?: 0,
            missingRealIp24h = deploy?.missingRealIp24h ?: 0,
            defaultToken = deploy?.defaultToken ?: false,
            lastSourceIp = securityStats.lastSourceIp,
            proxiedWithoutPublicUrl = deploy?.proxiedWithoutPublicUrl ?: false,
        )
        val errorsByPlugin = pluginErrors?.byPlugin1h().orEmpty()
        val requests = requestStore?.counts() ?: RequestCounts()
        val logs = OverviewLogs(warn1h = logStats.warn1h, error1h = logStats.error1h)

        val outcome = OverviewRules.evaluate(
            RuleInputs(
                now = now,
                bots = bots,
                loadFailures = plugins.loadFailed,
                loadedPluginIds = plugins.loadedIds,
                runtimeErrorsByPlugin = errorsByPlugin,
                error1h = logs.error1h,
                dispatchP95Ms = latencyWatch.lastP95,
                dispatchSlowSince = latencyWatch.slowSince,
                heapUsedBytes = res.heapUsedBytes,
                heapMaxBytes = res.heapMaxBytes,
                diskFreeBytes = diskFree,
                permission = permission,
                requests = requests,
                security = security,
            ),
        )
        return OverviewDto(
            generatedAt = now,
            attention = outcome.attention,
            checks = outcome.checks,
            bots = bots,
            plugins = OverviewPlugins(
                enabled = plugins.enabled,
                total = plugins.total,
                loadFailed = plugins.loadFailed,
                runtimeErrors1h = errorsByPlugin.values.sum(),
            ),
            resources = OverviewResources(
                heapUsedMb = res.heapUsedBytes / MB,
                heapMaxMb = res.heapMaxBytes / MB,
                cpuPercent = res.cpuPercent,
                threads = res.threads,
                diskFreeGb = diskFree?.let { Math.round(it / GB * 10) / 10.0 } ?: 0.0,
            ),
            security = security,
            env = env,
            logs = logs,
            requestsPending = requests.total,
        )
    }

    private inline fun <T> safe(default: T, block: () -> T): T = try {
        block()
    } catch (_: Throwable) {
        default
    }

    private companion object {
        const val MB = 1024L * 1024
        const val GB = 1024.0 * 1024 * 1024
    }
}

/** JVM 资源采样（堆、进程 CPU、线程数）。全部来自 MXBean，开销很小，每次请求现取。 */
public object ResourceSampler {
    public data class Sample(val heapUsedBytes: Long, val heapMaxBytes: Long, val cpuPercent: Double, val threads: Int)

    public fun sample(): Sample {
        val heap = ManagementFactory.getMemoryMXBean().heapMemoryUsage
        val max = if (heap.max > 0) heap.max else heap.committed
        val cpu = runCatching {
            val os = ManagementFactory.getOperatingSystemMXBean() as? com.sun.management.OperatingSystemMXBean
            val load = os?.processCpuLoad ?: -1.0
            if (load < 0) 0.0 else Math.round(load * 1000) / 10.0
        }.getOrDefault(0.0)
        return Sample(
            heapUsedBytes = heap.used,
            heapMaxBytes = max,
            cpuPercent = cpu,
            threads = ManagementFactory.getThreadMXBean().threadCount,
        )
    }
}
