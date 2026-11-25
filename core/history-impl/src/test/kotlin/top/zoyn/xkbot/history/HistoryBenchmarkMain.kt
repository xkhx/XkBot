package top.zoyn.xkbot.history

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import top.zoyn.xkbot.api.history.ConversationKey
import top.zoyn.xkbot.api.history.ConversationType
import top.zoyn.xkbot.api.history.HistoryOrder
import top.zoyn.xkbot.api.history.HistoryQuery
import top.zoyn.xkbot.api.history.MessageDirection
import top.zoyn.xkbot.api.history.MessageKey
import top.zoyn.xkbot.api.history.TimeSource
import top.zoyn.xkbot.api.message.message

/**
 * 10 万条规模的性能基准。
 *
 * 不通过 JUnit 跑（Gradle 的测试发现机制会把它当普通用例，且长时间灌库会拖慢/干扰回归），
 * 而是用独立 JVM 的 Gradle 任务：
 *
 * ```
 * ./gradlew :core:history-impl:historyBenchmark
 * ```
 *
 * 用真实表结构 + 真实查询路径（Flyway 迁移、`HistoryRepository`、`DefaultChatHistoryService`）。
 */
object HistoryBenchmark {

    private val key = ConversationKey("onebot11", 1661492751L, ConversationType.GROUP, "970509047")

    /** 跑一遍基准并写入 [out]。默认 10 万条、每批 500。 */
    suspend fun run(out: Appendable, total: Int = 100_000, batchSize: Int = 500) {
        val name = "bench_${System.nanoTime()}"
        val ds = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = "jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;MODE=MYSQL"
                driverClassName = "org.h2.Driver"
                maximumPoolSize = 4
            },
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val runtime = HistoryRuntime(ds, HistorySettings(), scope, "h2")
        try {
            runtime.start()
            runtime.setScopeEnabled(key, true)
            val repo = HistoryRepository(org.jetbrains.exposed.v1.jdbc.Database.connect(ds))
            val service = runtime.service
            val base = 1_700_000_000_000L

            val writeStart = System.nanoTime()
            var written = 0
            while (written < total) {
                val rows = (written until minOf(written + batchSize, total)).map { i ->
                    HistoryRepository.Row(
                        scope = key,
                        messageId = "m$i",
                        senderId = (i % 50).toLong(),
                        senderName = "user${i % 50}",
                        text = "第 $i 条消息，内容长度中等，用于测试关键词检索与统计扫表的表现。",
                        message = message { text("第 $i 条消息") },
                        sentAt = null,
                        receivedAt = base + i,
                        effectiveAt = base + i,
                        timeSource = TimeSource.LOCAL_RECEIVE,
                        direction = if (i % 10 == 0) MessageDirection.OUTBOUND else MessageDirection.INBOUND,
                        replyToMessageId = null,
                    )
                }
                repo.insertBatch(rows)
                written += rows.size
            }
            val writeMs = (System.nanoTime() - writeStart) / 1_000_000
            out.appendLine("写入 $total 条：${writeMs}ms（${total * 1000L / maxOf(writeMs, 1)} 条/秒，每批 $batchSize）")

            suspend fun time(label: String, block: suspend () -> Any?) {
                block() // 预热一次，避免把类加载/JIT 算进首个数字
                val start = System.nanoTime()
                val result = block()
                val ms = (System.nanoTime() - start) / 1_000_000.0
                out.appendLine("%-44s %9.2f ms   %s".format(label, ms, result ?: ""))
            }

            time("query limit=100（最近 100 条 DESC）") {
                service.query(HistoryQuery(scope = key, order = HistoryOrder.DESC, limit = 100)).items.size
            }
            time("query limit=500（最大页）") {
                service.query(HistoryQuery(scope = key, order = HistoryOrder.DESC, limit = 500)).items.size
            }
            time("query 时间区间（1 万条里取 100）") {
                service.query(HistoryQuery(scope = key, fromInclusive = base + 50_000, toExclusive = base + 60_000, limit = 100)).items.size
            }
            time("query 按发送者（1/50 的消息）") {
                service.query(HistoryQuery(scope = key, senderId = 7L, limit = 100)).items.size
            }
            time("statistics 全量计数 + 参与人数") {
                val s = service.statistics(HistoryQuery(scope = key))
                "${s.count} 条 / ${s.participantCount} 人"
            }
            time("statistics + keyword（30 天窗内扫表）") {
                service.statistics(
                    HistoryQuery(scope = key, keyword = "关键词", fromInclusive = base, toExclusive = base + 100_000L * 1000),
                ).count
            }
            time("query + keyword（30 天窗内取 100）") {
                service.query(
                    HistoryQuery(scope = key, keyword = "第 99999", fromInclusive = base, toExclusive = base + 100_000L * 1000, limit = 100),
                ).items.size
            }
            time("get 按消息 ID（唯一索引）") { service.get(MessageKey(key, "m99999"))?.recordId }
            time("context before/after 各 20") {
                service.context(MessageKey(key, "m50000"), before = 20, after = 20).items.size
            }
            time("snapshotBounds（最新一行）") { repo.snapshotBounds(key).second }
            time("保留期清理 deleteBefore 500 条（走 ix_history_effective）") {
                repo.deleteBefore(null, base + 500, 500, System.currentTimeMillis())
            }
            time("总量兜底 deleteOldest 500 条") { repo.deleteOldest(500) }
        } finally {
            runBlocking { runtime.stop() }
            scope.cancel()
            ds.close()
        }
    }
}

/** 入口：`./gradlew :core:history-impl:historyBenchmark`。 */
fun main() = runBlocking {
    val sb = StringBuilder()
    HistoryBenchmark.run(sb)
    println(sb.toString())
}
