package top.zoyn.xkbot.permission.luckperms

import me.lucko.luckperms.common.plugin.bootstrap.LuckPermsBootstrap
import me.lucko.luckperms.common.plugin.classpath.ClassPathAppender
import me.lucko.luckperms.common.plugin.logging.PluginLogger
import me.lucko.luckperms.common.plugin.logging.Slf4jPluginLogger
import me.lucko.luckperms.common.plugin.scheduler.SchedulerAdapter
import net.luckperms.api.platform.Platform
import org.slf4j.Logger
import java.nio.file.Path
import java.time.Instant
import java.util.Collections
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CountDownLatch

/**
 * XkBot 适配 LuckPerms 的 [LuckPermsBootstrap]。
 *
 * 阶段 1（M6a）骨架：
 * - 提供 [PluginLogger] / [SchedulerAdapter] / [ClassPathAppender]，使 LP 内部代码
 *   在阶段 6b 启动时可以按 LP 既定流程运行。
 * - 不在阶段 1 触发 `plugin.load() / enable()`；仅满足"实例化即可"的契约（
 *   [LuckPermsPermissionProvider.start] 只是 new 出来后就停手）。
 *
 * 平台标识：
 * - [Platform.Type] 暂取 [Platform.Type.STANDALONE]，最贴近"非 MC 运行环境"。
 * - [getServerBrand] 固定 `xkbot`，便于 LP 日志 / web editor 区分来源。
 *
 * 玩家映射：
 * - 阶段 1 全部返回空：QQ 用户与 LP 内部 UUID 的映射在 [LuckPermsSubjectMapper] 中
 *   已有定义，但阶段 6b 实现 `BotLuckPermsPlugin` 时才会真正接进 LP 上下文管理器。
 */
internal class BotLuckPermsBootstrap(
    private val dataDirectory: Path,
    slf4jLogger: Logger,
    private val version: String,
) : LuckPermsBootstrap {

    private val pluginLogger: PluginLogger = Slf4jPluginLogger(slf4jLogger)
    private val schedulerAdapter: BotSchedulerAdapter = BotSchedulerAdapter()
    private val classPathAppender: BotClassPathAppender = BotClassPathAppender(
        parent = BotLuckPermsBootstrap::class.java.classLoader,
    )

    private val loadLatch = CountDownLatch(1)
    private val enableLatch = CountDownLatch(1)

    /** 由阶段 6b 的 enable 钩子设置；阶段 1 保持为 [Instant.EPOCH] 占位。 */
    @Volatile
    private var startupTime: Instant = Instant.EPOCH

    override fun getPluginLogger(): PluginLogger = pluginLogger

    override fun getScheduler(): SchedulerAdapter = schedulerAdapter

    override fun getClassPathAppender(): ClassPathAppender = classPathAppender

    override fun getLoadLatch(): CountDownLatch = loadLatch

    override fun getEnableLatch(): CountDownLatch = enableLatch

    override fun getVersion(): String = version

    override fun getStartupTime(): Instant = startupTime

    override fun getType(): Platform.Type = Platform.Type.STANDALONE

    override fun getServerBrand(): String = "xkbot"

    override fun getServerVersion(): String = version

    override fun getDataDirectory(): Path = dataDirectory

    override fun getPlayer(uniqueId: UUID): Optional<*> = Optional.empty<Any>()

    override fun lookupUniqueId(username: String): Optional<UUID> = Optional.empty()

    override fun lookupUsername(uniqueId: UUID): Optional<String> = Optional.empty()

    override fun getPlayerCount(): Int = 0

    override fun getPlayerList(): Collection<String> = Collections.emptyList()

    override fun getOnlinePlayers(): Collection<UUID> = Collections.emptyList()

    override fun isPlayerOnline(uniqueId: UUID): Boolean = false

    /**
     * 关闭内部线程池。阶段 1 仅由 [LuckPermsPermissionProvider.stop] 调用；
     * 阶段 6b 的 LP plugin disable 流程也会经过这里。
     */
    fun shutdown() {
        runCatching { schedulerAdapter.shutdownScheduler() }
        runCatching { schedulerAdapter.shutdownExecutor() }
        runCatching { classPathAppender.close() }
    }
}
