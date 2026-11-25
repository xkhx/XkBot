package top.zoyn.xkbot.history

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.history.ConversationType
import top.zoyn.xkbot.api.history.ConversationKey
import top.zoyn.xkbot.api.history.HistoryOrder
import top.zoyn.xkbot.api.history.HistoryQuery
import top.zoyn.xkbot.api.history.MessageDirection
import top.zoyn.xkbot.api.history.MessageKey
import top.zoyn.xkbot.api.history.TimeSource
import top.zoyn.xkbot.api.message.message
import java.nio.file.Files
import java.nio.file.Path

/**
 * 规模基准（不是回归测试）：默认禁用，需要时去掉 @Disabled 跑一次。
 *
 * 用真实表结构 + 真实查询路径（`HistoryRepository` / `DefaultChatHistoryService`），
 * 结果写到 `build/history-bench.txt`，避免依赖 Gradle 的 stdout 转储。
 */
class HistoryScaleBenchmarkTest {

    private val key = ConversationKey("onebot11", 1661492751L, ConversationType.GROUP, "970509047")

    @Test
    @Disabled("性能基准，按需手动开启；Gradle 默认不发现本类，需在独立 JVM 里跑（见 docs/chat-history.md 性能小节）")
    fun `十万条规模下的写入与查询耗时`() = runBlocking {
        val report = StringBuilder()
        val name = "bench_${System.nanoTime()}"
        val ds = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = "jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;MODE=MYSQL"
                driverClassName = "org.h2.Driver"
                maximumPoolSize = 4
            },
        )
        val settings = HistorySettings()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        val runtime = HistoryRuntime(ds, settings, scope, "h2")
        try {
            runtime.start()
            runtime.setScopeEnabled(key, true)
            val repo = HistoryRepository(org.jetbrains.exposed.v1.jdbc.Database.connect(ds))
            val service = runtime.service

            val total = 100_000
            val batchSize = 500
            val base = 1_700_000_000_000L
            var written = 0
            val writeStart = System.nanoTime()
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
            report.appendLine("写入 $total 条：${writeMs}ms（${total * 1000L / maxOf(writeMs, 1)} 条/秒，每批 $batchSize）")

            suspend fun time(label: String, block: suspend () -> Any?) {
                val start = System.nanoTime()
                val result = block()
                val ms = (System.nanoTime() - start) / 1_000_000.0
                report.appendLine("%-46s %8.1f ms   %s".format(label, ms, result ?: ""))
            }

            time("query limit=100（最近 100 条，DESC）") {
                service.query(HistoryQuery(scope = key, order = HistoryOrder.DESC, limit = 100)).items.size
            }
            time("query limit=500（最大页）") {
                service.query(HistoryQuery(scope = key, order = HistoryOrder.DESC, limit = 500)).items.size
            }
            time("query 时间区间 + ASC（中段 1 万条里取 100）") {
                service.query(
                    HistoryQuery(
                        scope = key,
                        fromInclusive = base + 50_000,
                        toExclusive = base + 60_000,
                        limit = 100,
                    ),
                ).items.size
            }
            time("query 按发送者过滤（1/50 的消息）") {
                service.query(HistoryQuery(scope = key, senderId = 7L, limit = 100)).items.size
            }
            time("statistics 全量计数（10 万条）") {
                service.statistics(HistoryQuery(scope = key)).count
            }
            time("statistics + keyword（CLOB 全扫）") {
                service.statistics(HistoryQuery(scope = key, keyword = "关键词")).count
            }
            time("query + keyword（CLOB 全扫后取 100）") {
                service.query(HistoryQuery(scope = key, keyword = "第 99999", limit = 100)).items.size
            }
            time("get 按消息 ID（唯一索引）") {
                service.get(MessageKey(key, "m99999"))?.recordId
            }
            time("context before/after 各 20") {
                service.context(MessageKey(key, "m50000"), before = 20, after = 20).items.size
            }
            time("保留期清理：删 500 条（cutoff=最早 500 条之后）") {
                repo.deleteBefore(null, base + 500, 500, System.currentTimeMillis())
            }
            time("总量兜底：淘汰最旧 500 条") {
                repo.deleteOldest(500)
            }
            time("snapshotBounds（当前会话最新一行）") {
                repo.snapshotBounds(key).second
            }
        } finally {
            kotlinx.coroutines.runBlocking { runtime.stop() }
            scope.cancel()
            ds.close()
        }
        val out = Path.of("build", "history-bench.txt")
        Files.createDirectories(out.parent)
        Files.writeString(out, report.toString())
    }
}
