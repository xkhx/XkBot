package top.zoyn.xkbot.permission.luckperms.lp

import me.lucko.luckperms.common.plugin.bootstrap.LuckPermsBootstrap
import me.lucko.luckperms.common.plugin.classpath.ClassPathAppender
import me.lucko.luckperms.common.plugin.logging.PluginLogger
import me.lucko.luckperms.common.plugin.logging.Slf4jPluginLogger
import me.lucko.luckperms.common.plugin.scheduler.SchedulerAdapter
import net.luckperms.api.platform.Platform
import org.slf4j.Logger
import java.net.URL
import java.nio.file.Path
import java.time.Instant
import java.util.Collections
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CountDownLatch

/**
 * XkBot 适配 LuckPerms 的 [LuckPermsBootstrap]。
 *
 * 阶段 6b-2-B: 实现完整 [LuckPermsBootstrap] 契约，使 lp-CL 中的 LP 内部代码（[me.lucko.luckperms.common.plugin.AbstractLuckPermsPlugin]）
 * 在 `plugin.load() / enable()` 流程中能正确读取 dataDir、调度任务、追加 jar 到 classpath。
 *
 * **类加载约束**: 本类必须由 lp-CL 加载。`LuckPermsBootstrap` 接口在 lp-CL；
 * 通过 framework-CL 加载会出现"同名异类"，导致 LP 内部 cast 失败。
 *
 * 平台标识: 
 * - [Platform.Type] 取 [Platform.Type.STANDALONE]，最贴近"非 MC 运行环境"。
 * - [getServerBrand] 固定 `xkbot`，便于 LP 日志 / web editor 区分来源。
 *
 * 玩家映射: 
 * - 全部返回空: QQ 用户与 LP 内部 UUID 的映射在 framework-CL 的 [top.zoyn.xkbot.permission.luckperms.LuckPermsSubjectMapper] 中处理，
 *   不通过 bootstrap 上报到 LP；LP 自己不需要"在线玩家列表"概念。
 *
 * @param dataDirectory LP 数据目录（含 storage 文件、libs/、translations/ 等）。可以传相对
 *   path——[getDataDirectory] 会在返回前 toAbsolutePath().normalize()，因为 LP 5.x 的 H2
 *   ConnectionFactory 直接把这个路径拼进 `jdbc:h2:<dir>/luckperms-h2-v2`，新版 H2 拒绝隐式
 *   相对 path（`JdbcSQLNonTransientConnectionException: A file path that is implicitly
 *   relative to the current working directory is not allowed`）。
 * @param slf4jLogger 上层注入的 SLF4J Logger，将被 [Slf4jPluginLogger] 包装。
 * @param version 版本号，仅日志展示用。
 * @param urlSink lp-CL 的 `addUrl` 引用；由 framework-CL [top.zoyn.xkbot.permission.luckperms.LuckPermsRuntime]
 *   构造闭包注入。`(URL) -> Unit` 经由 `kotlin.jvm.functions.Function1` + `java.net.URL`
 *   两条共享路径跨 CL，是 lp-CL 与 framework-CL 之间安全的"值类型"边界。
 */
internal class BotLuckPermsBootstrap(
    private val dataDirectory: Path,
    slf4jLogger: Logger,
    private val version: String,
    urlSink: (URL) -> Unit,
) : LuckPermsBootstrap {

    private val pluginLogger: PluginLogger = Slf4jPluginLogger(slf4jLogger)
    private val schedulerAdapter: BotSchedulerAdapter = BotSchedulerAdapter()
    private val classPathAppender: BotClassPathAppender = BotClassPathAppender(urlSink)

    private val loadLatch = CountDownLatch(1)
    private val enableLatch = CountDownLatch(1)

    /** 由 plugin.enable 钩子设置；初始保持 [Instant.EPOCH] 占位。 */
    @Volatile
    private var startupTime: Instant = Instant.EPOCH

    /**
     * BotLuckPermsPlugin 在 plugin.enable 开始时调用。LP `AbstractLuckPermsPlugin.enable`
     * 末尾的耗时统计读取本字段做差。
     */
    fun markStarted() {
        startupTime = Instant.now()
    }

    override fun getPluginLogger(): PluginLogger = pluginLogger

    override fun getScheduler(): SchedulerAdapter = schedulerAdapter

    override fun getClassPathAppender(): ClassPathAppender = classPathAppender

    override fun getLoadLatch(): CountDownLatch = loadLatch

    override fun getEnableLatch(): CountDownLatch = enableLatch

    override fun getVersion(): String = version

    override fun getStartupTime(): Instant = startupTime

    override fun getType(): Platform.Type = Platform.Type.STANDALONE

    override fun getServerBrand(): String = "XkBot Console"

    override fun getServerVersion(): String = "XkBot/$version"

    override fun getDataDirectory(): Path = dataDirectory.toAbsolutePath().normalize()

    override fun getPlayer(uniqueId: UUID): Optional<*> = Optional.empty<Any>()

    override fun lookupUniqueId(username: String): Optional<UUID> {
        // LP /lp user <qq> 命令传入 QQ 号字符串，转成框架的 UUID 映射
        val qq = username.toLongOrNull() ?: return Optional.empty()
        return Optional.of(
            UUID.nameUUIDFromBytes("xkbot:qq-user:$qq".toByteArray(java.nio.charset.StandardCharsets.UTF_8))
        )
    }

    override fun lookupUsername(uniqueId: UUID): Optional<String> = Optional.empty()

    override fun getPlayerCount(): Int = 0

    override fun getPlayerList(): Collection<String> = Collections.emptyList()

    override fun getOnlinePlayers(): Collection<UUID> = Collections.emptyList()

    override fun isPlayerOnline(uniqueId: UUID): Boolean = false

    /**
     * 关闭内部线程池。由 framework-CL 的 [top.zoyn.xkbot.permission.luckperms.LuckPermsRuntime.close] 调用，
     * 在 `plugin.disable` 之后执行（plugin.disable 已经走了 LP 自己的 shutdown 路径，
     * 这里只清自家持有的 scheduler / appender 资源）。
     */
    fun shutdown() {
        runCatching { schedulerAdapter.shutdownScheduler() }
        runCatching { schedulerAdapter.shutdownExecutor() }
        runCatching { classPathAppender.close() }
    }
}
