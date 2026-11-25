package top.zoyn.xkbot.history

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.history.ChatHistoryService
import top.zoyn.xkbot.api.history.ConversationKey
import top.zoyn.xkbot.api.history.CoverageKind
import java.util.concurrent.ConcurrentHashMap
import javax.sql.DataSource

/**
 * 聊天历史运行时：迁移、写入队列、查询服务、保留期任务的生命周期持有者。
 *
 * 由应用组合入口创建，通过构造参数把只读服务注入插件上下文，**不**注册到 `ServiceRegistry`。
 * 复用框架数据源，不关闭它。
 */
public class HistoryRuntime(
    private val dataSource: DataSource,
    private val settings: HistorySettings,
    private val scope: CoroutineScope,
    private val driver: String,
    /**
     * 覆盖范围判定。允许 suspend：官方 Bot 需要查平台的群接收设置（`recv_msg_setting`）
     * 才能断言是不是全量群消息，不能靠"收到过非 @ 消息"推断。
     */
    private val coverageProvider: suspend (ConversationKey) -> CoverageKind = { CoverageKind.UNKNOWN },
) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(HistoryRuntime::class.java)

    /** 会话是否启用的缓存；开关变更时主动失效。 */
    private val scopeCache = ConcurrentHashMap<ConversationKey, Boolean>()

    private var repository: HistoryRepository? = null
    private var worker: HistoryWriteWorker? = null
    private var retentionJob: Job? = null

    /** 只读查询服务；全局关闭时为禁用实现（状态可查、其余明确报错）。 */
    @Volatile
    public var service: ChatHistoryService = DisabledChatHistoryService()
        private set

    /** 写入通道；全局关闭时为 null，应用侧据此决定是否注册监听。 */
    @Volatile
    public var recorder: HistoryRecorder? = null
        private set

    /** 启动：迁移 → 建仓库 → 起写入协程 → 起保留期任务。 */
    public fun start() {
        if (!settings.enabled) {
            logger.info("聊天记录功能未启用（history.enabled=false）")
            service = DisabledChatHistoryService()
            return
        }
        settings.validate()
        val dialect = driver.lowercase()
        if (dialect != "h2") {
            // 首版只验证并支持 H2；其他后端必须在通过兼容测试后才能宣称支持
            throw IllegalStateException(
                "聊天记录功能当前仅支持 H2 数据库，检测到 driver=$driver。" +
                    "请改用 H2，或在 history.enabled=false 时关闭该功能。",
            )
        }

        // 历史表与框架其它表共用同一个 schema，而框架自己在库里已有数据。
        // Flyway 的 baselineOnMigrate 在"schema 非空"时会打一个基线并**跳过基线版本及更早的迁移**；
        // 默认基线版本是 1，而本模块的 V1 恰好就是建表 DDL —— 结果就是基线打上了、表却没建。
        // 因此：① 基线版本压到 0，让 V1 永远会执行；② 对已经被错误基线（版本 1）跳过的库做自愈。
        dropStaleBaselineIfNeeded()
        Flyway.configure(this.javaClass.classLoader)
            .dataSource(dataSource)
            .locations("classpath:db/migration/history/h2")
            .table(SCHEMA_HISTORY_TABLE)
            .baselineOnMigrate(true)
            .baselineVersion("0")
            .load()
            .migrate()

        val database = Database.connect(dataSource)
        val repo = HistoryRepository(database)
        val writeWorker = HistoryWriteWorker(scope, repo, settings)
        writeWorker.start()

        repository = repo
        worker = writeWorker
        service = DefaultChatHistoryService(repo, writeWorker, settings, coverageProvider)
        recorder = HistoryRecorder(settings, writeWorker, repo) { conversationScope ->
            isScopeEnabled(conversationScope)
        }

        retentionJob = scope.launch {
            // 启动后先等一分钟，避开启动高峰；随后每 6 小时清一次
            delay(INITIAL_RETENTION_DELAY_MS)
            while (isActive) {
                runCatching { purgeOnce() }.onFailure { logger.warn("保留期清理失败：{}", it.message) }
                delay(RETENTION_INTERVAL_MS)
            }
        }
        logger.info(
            "聊天记录服务已启动：保留 {} 天（墓碑 {} 天）、总量上限 {}、队列 {}",
            settings.retentionDays, settings.tombstoneRetentionDays, settings.maxRowsTotal, settings.queueCapacity,
        )
        // 全局开启不等于会采集：一个会话都没启用时不会有任何正文入库，启动就要提醒，
        // 避免部署方以为"开了就自动记录"
        val enabledScopes = runCatching { kotlinx.coroutines.runBlocking { repo.collectingScopes().size } }.getOrDefault(0)
        logger.info("已开启采集的会话数：{}", enabledScopes)
        if (!settings.recordOutgoing) {
            logger.info("history.record-outgoing=false：不会记录机器人发出的消息")
        }
        if (enabledScopes == 0) {
            logger.warn(
                "聊天记录已开启但没有任何会话启用采集，不会记录任何消息；" +
                    "请用 /history enable（当前会话）或 /history enable all（已知会话）开启",
            )
        }
    }

    /** 停止：排空队列、结束保留期任务。 */
    public suspend fun stop() {
        retentionJob?.cancel()
        retentionJob = null
        worker?.stop(settings.shutdownTimeoutMillis)
        worker = null
        recorder = null
        repository = null
        logger.info("聊天记录服务已停止")
    }

    override fun close() {
        retentionJob?.cancel()
    }

    // ------------------------------------------------------------------
    // 给管理命令用的门面
    // ------------------------------------------------------------------

    /** 开启/关闭某个会话的采集。 */
    public suspend fun setScopeEnabled(scope: ConversationKey, enabled: Boolean, retentionDays: Int? = null) {
        val repo = repository ?: throw IllegalStateException("聊天记录功能未启用")
        repo.setScopeState(scope, enabled, retentionDays, System.currentTimeMillis())
        scopeCache[scope] = enabled
    }

    /** 批量开启"机器人已知的会话"。 */
    public suspend fun enableAll(scopes: Collection<ConversationKey>): Int {
        var count = 0
        for (conversation in scopes) {
            setScopeEnabled(conversation, true)
            count++
        }
        return count
    }

    /** 当前处于采集状态的会话。 */
    public suspend fun collectingScopes(): List<ConversationKey> =
        repository?.collectingScopes().orEmpty()

    /** 状态摘要，供 `/history status` 输出。 */
    public suspend fun statusText(): String {
        if (!settings.enabled) return "聊天记录：全局关闭"
        val stats = worker?.stats()
        val collecting = collectingScopes().size
        return buildString {
            append("聊天记录：全局启用，已启用采集的会话 ").append(collecting).append(" 个")
            if (stats != null) {
                append("；队列深度 ").append(stats.depth)
                    .append("，入队 ").append(stats.enqueued)
                    .append("，提交 ").append(stats.committed)
                    .append("，丢弃 ").append(stats.dropped)
                    .append("，失败 ").append(stats.failed)
            }
            append("；保留 ").append(settings.retentionDays).append(" 天")
            if (settings.maxRowsTotal > 0) append("，总量上限 ").append(settings.maxRowsTotal)
        }
    }

    /** 清理早于指定时间的正文；返回删除条数。 */
    public suspend fun purgeBefore(cutoff: Long): Int {
        val repo = repository ?: return 0
        var total = 0
        while (true) {
            val deleted = repo.deleteBefore(null, cutoff, PURGE_BATCH, System.currentTimeMillis())
            total += deleted
            if (deleted < PURGE_BATCH) break
        }
        return total
    }

    /**
     * 自愈：迁移记录表存在、但消息表不存在 —— 说明这个库曾被错误的基线（版本 1）跳过了 V1。
     *
     * 只删本模块自己的迁移记录表，让它按 `baselineVersion=0` 重新执行 V1 建表；
     * 不触碰任何业务表。首次部署（两张表都不存在）时什么都不做。
     */
    private fun dropStaleBaselineIfNeeded() {
        runCatching {
            dataSource.connection.use { conn ->
                fun tableExists(name: String): Boolean = conn.prepareStatement(
                    "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE UPPER(TABLE_NAME) = ?",
                ).use { statement ->
                    statement.setString(1, name.uppercase())
                    statement.executeQuery().use { row -> row.next() && row.getInt(1) > 0 }
                }
                if (tableExists(MESSAGES_TABLE) || !tableExists(SCHEMA_HISTORY_TABLE)) return@use
                conn.createStatement().use { it.execute("DROP TABLE IF EXISTS $SCHEMA_HISTORY_TABLE") }
                logger.warn(
                    "历史消息表缺失但迁移记录存在（旧版基线跳过了 V1），已重置 {} 并重新执行迁移",
                    SCHEMA_HISTORY_TABLE,
                )
            }
        }.onFailure { logger.warn("检查历史迁移记录失败，继续尝试迁移：{}", it.message) }
    }

    private suspend fun isScopeEnabled(scope: ConversationKey): Boolean {
        scopeCache[scope]?.let { return it }
        val repo = repository ?: return false
        val enabled = repo.scopeState(scope)?.enabled ?: false
        scopeCache[scope] = enabled
        return enabled
    }

    private suspend fun purgeOnce() {
        val repo = repository ?: return
        val now = System.currentTimeMillis()
        val dayMillis = 24L * 60 * 60 * 1000

        // 1) 正文到期
        val bodyCutoff = now - settings.retentionDays * dayMillis
        var bodyDeleted = 0
        while (true) {
            val deleted = repo.deleteBefore(null, bodyCutoff, PURGE_BATCH, now)
            bodyDeleted += deleted
            if (deleted < PURGE_BATCH) break
        }

        // 2) 墓碑到期
        val tombstoneCutoff = now - settings.tombstoneRetentionDays * dayMillis
        var tombstoneDeleted = 0
        while (true) {
            val deleted = repo.reapTombstones(tombstoneCutoff, PURGE_BATCH)
            tombstoneDeleted += deleted
            if (deleted < PURGE_BATCH) break
        }

        // 3) 总量兜底：超限时从最旧开始淘汰
        if (settings.maxRowsTotal > 0) {
            val total = repo.totalRows()
            if (total > settings.maxRowsTotal) {
                val overflow = total - settings.maxRowsTotal
                logger.warn("历史记录总量 {} 超过上限 {}，开始淘汰最旧的 {} 条", total, settings.maxRowsTotal, overflow)
                var removed = 0L
                while (removed < overflow) {
                    val want = minOf(overflow - removed, PURGE_BATCH.toLong()).toInt()
                    // 只淘汰最旧的若干条：绝不把整个表当"超限"清空
                    val deleted = repo.deleteOldest(want)
                    if (deleted == 0) break
                    removed += deleted
                }
                if (removed > 0) logger.info("历史记录总量兜底淘汰完成：删除最旧 {} 条", removed)
            }
        }

        if (bodyDeleted > 0 || tombstoneDeleted > 0) {
            logger.info("历史清理完成：正文 {} 条，墓碑 {} 条", bodyDeleted, tombstoneDeleted)
        }
    }

    private companion object {
        const val SCHEMA_HISTORY_TABLE: String = "xkbot_history_schema_history"
        const val MESSAGES_TABLE: String = "xkbot_history_messages"
        const val PURGE_BATCH: Int = 500
        private const val INITIAL_RETENTION_DELAY_MS: Long = 60_000
        private const val RETENTION_INTERVAL_MS: Long = 6 * 60 * 60 * 1000L
    }
}
