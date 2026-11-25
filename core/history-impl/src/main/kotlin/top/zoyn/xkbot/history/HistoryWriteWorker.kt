package top.zoyn.xkbot.history

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds

/**
 * 有界写入队列与提交屏障。
 *
 * 设计要点（规划 §7.2）：
 * - 事件回调只入队，不做长事务
 * - 单协程批处理写库，批次内幂等
 * - `snapshot()` 通过提交屏障等待"调用前已入队"的数据落库，而不是 sleep
 * - 队列满时有界等待，仍失败则记录缺口，绝不静默丢弃
 */
internal class HistoryWriteWorker(
    private val scope: CoroutineScope,
    private val repository: HistoryRepository,
    private val settings: HistorySettings,
) {
    private val logger = LoggerFactory.getLogger(HistoryWriteWorker::class.java)
    private val queue = Channel<HistoryRepository.Row>(capacity = settings.queueCapacity)

    /** 提交信号：每批提交后 `trySend` 一次，让 `awaitCommit` 挂起等待而不是轮询。 */
    private val commitSignal = Channel<Unit>(Channel.CONFLATED)

    /** 已入队总数 / 已提交总数，用于提交屏障。 */
    private val enqueued = AtomicLong(0)
    private val committed = AtomicLong(0)

    private val dropped = AtomicLong(0)
    private val failed = AtomicLong(0)
    private var job: Job? = null

    fun start() {
        if (job != null) return
        job = scope.launch { loop() }
        logger.info("历史写入队列已启动：容量={} 批次={}", settings.queueCapacity, settings.batchSize)
    }

    /** 入队；队列满时有界等待，失败返回 false 由调用方记录缺口。 */
    suspend fun enqueue(row: HistoryRepository.Row): Boolean {
        val accepted = withTimeoutOrNull(settings.enqueueTimeoutMillis.milliseconds) {
            queue.send(row)
            true
        } ?: false
        if (accepted) {
            enqueued.incrementAndGet()
        } else {
            dropped.incrementAndGet()
            logger.warn("历史队列已满，丢弃一条消息（累计丢弃 {}）", dropped.get())
        }
        return accepted
    }

    /**
     * 等待调用时刻之前已入队的数据全部提交。
     *
     * 用信号而不是轮询：每批提交后 `trySend` 一次，`awaitCommit` 在没有新提交时挂起，
     * 不再每 5ms 空转一次。
     *
     * @return true 表示已提交到位；false 表示超时（调用方应返回不可用错误，而不是假装成功）
     */
    suspend fun awaitCommit(timeoutMs: Long): Boolean {
        val target = enqueued.get()
        if (committed.get() >= target) return true
        return withTimeoutOrNull(timeoutMs.milliseconds) {
            while (committed.get() < target) {
                // 有提交就醒来重检；信号是 conflated，落后批次会被合并，不会漏掉最后一次
                commitSignal.receiveCatching()
            }
            true
        } == true
    }

    /** 停止接收新数据并排空队列。 */
    suspend fun stop(timeoutMs: Long) {
        queue.close()
        val drained = withTimeoutOrNull(timeoutMs.milliseconds) { job?.join() } != null
        if (!drained) {
            logger.warn("历史队列排空超时：剩余未提交约 {} 条", enqueued.get() - committed.get())
        }
        job = null
        logger.info(
            "历史写入队列已停止：入队 {} 提交 {} 丢弃 {} 失败 {}",
            enqueued.get(), committed.get(), dropped.get(), failed.get(),
        )
    }

    /** 运行期计数，供状态与诊断使用。 */
    fun stats(): Stats = Stats(
        depth = queueDepth(),
        enqueued = enqueued.get(),
        committed = committed.get(),
        dropped = dropped.get(),
        failed = failed.get(),
    )

    private fun queueDepth(): Int = enqueued.get().toInt() - committed.get().toInt()

    private suspend fun loop() {
        val batch = ArrayList<HistoryRepository.Row>(settings.batchSize)
        while (scope.isActive && !queue.isClosedForReceive) {
            batch.clear()
            // 收第一批（阻塞等待），随后在短时间内尽力补满一批
            val first = withTimeoutOrNull(settings.flushIntervalMillis.milliseconds) { queue.receiveCatching().getOrNull() }
            if (first == null) continue
            batch += first
            while (batch.size < settings.batchSize) {
                val next = queue.tryReceive().getOrNull() ?: break
                batch += next
            }
            writeBatch(batch)
        }
        // 关闭后把剩余数据写完
        while (true) {
            val rest = queue.tryReceive().getOrNull() ?: break
            batch.clear()
            batch += rest
            while (batch.size < settings.batchSize) {
                val next = queue.tryReceive().getOrNull() ?: break
                batch += next
            }
            writeBatch(batch)
        }
    }

    private suspend fun writeBatch(batch: List<HistoryRepository.Row>) {
        if (batch.isEmpty()) return
        var attempt = 0
        while (true) {
            attempt++
            val result = runCatching { repository.insertBatch(batch) }
            if (result.isSuccess) {
                committed.addAndGet(batch.size.toLong())
                commitSignal.trySend(Unit)
                val (inserted, duplicates) = result.getOrThrow()
                if (duplicates > 0) {
                    logger.debug("历史批次写入 {} 条，去重 {} 条", inserted, duplicates)
                }
                return
            }
            val error = result.exceptionOrNull()
            if (attempt >= MAX_ATTEMPTS) {
                failed.addAndGet(batch.size.toLong())
                committed.addAndGet(batch.size.toLong())
                commitSignal.trySend(Unit)
                logger.error("历史批次写入失败（{} 条，已放弃并记录缺口）：{}", batch.size, error?.message)
                recordFailureGap(batch, error)
                return
            }
            logger.warn("历史批次写入失败，第 {} 次重试：{}", attempt, error?.message)
            delay(RETRY_DELAY_MS * attempt)
        }
    }

    private suspend fun recordFailureGap(batch: List<HistoryRepository.Row>, error: Throwable?) {
        val first = batch.first()
        runCatching {
            repository.addGap(
                scope = first.scope,
                kind = "WRITE_FAILED",
                detail = error?.message,
                at = System.currentTimeMillis(),
            )
        }
    }

    /** 运行期计数快照。 */
    internal data class Stats(
        val depth: Int,
        val enqueued: Long,
        val committed: Long,
        val dropped: Long,
        val failed: Long,
    )

    private companion object {
        private const val POLL_INTERVAL_MS: Long = 5L
        private const val RETRY_DELAY_MS: Long = 50L
        private const val MAX_ATTEMPTS: Int = 3
    }
}
