package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory

/**
 * 协程友好的令牌桶限流器，用于给"消息发送"类动作做主动节流，规避上游（QQ）风控掉线。
 *
 * 语义：
 * - 桶容量 [burst]，按 [perSecond] 速率持续补充令牌（连续补充，非整窗重置）。
 * - [acquire] 在 [mutex] 内 refill + 扣减一个令牌；不足时算出下一个令牌的等待时长并 [delay]，
 *   醒来重试。**排队而非丢弃**——发送被延迟，不会丢消息。
 * - mutex 内串行扣减保证并发下不超发。
 *
 * 等待累计超过 [warnThresholdMs] 时打一条 warn，提示发送积压（可能是发送速率长期超过配额）。
 *
 * 线程安全：所有状态读写都在 [mutex] 内。
 *
 * @param perSecond 每秒补充的令牌数（平均发送速率上限），必须 > 0
 * @param burst 桶容量（允许的突发条数），至少为 1
 * @param label 诊断日志标签（通常是连接 sessionLabel）
 */
internal class SendRateLimiter(
    private val perSecond: Double,
    private val burst: Int,
    private val label: String,
    private val warnThresholdMs: Long = 10_000L,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val logger = LoggerFactory.getLogger(SendRateLimiter::class.java)
    private val mutex = Mutex()

    private val capacity: Double = burst.coerceAtLeast(1).toDouble()
    private val ratePerMs: Double = (if (perSecond > 0) perSecond else 1.0) / 1000.0

    /** 当前可用令牌（可为小数）。初始满桶。 */
    private var tokens: Double = capacity
    private var lastRefillMs: Long = nowMs()

    /**
     * 获取一个令牌。令牌不足时挂起等待，直到拿到为止。
     *
     * 返回前累计等待时长会被记录；单次调用累计等待超过 [warnThresholdMs] 时打 warn。
     */
    suspend fun acquire() {
        var waitedMs = 0L
        while (true) {
            val sleepMs = mutex.withLock {
                refill()
                if (tokens >= 1.0) {
                    tokens -= 1.0
                    return@withLock 0L
                }
                // 还差多少令牌 → 换算成需要等待的毫秒
                val deficit = 1.0 - tokens
                (deficit / ratePerMs).toLong().coerceAtLeast(1L)
            }
            if (sleepMs == 0L) {
                if (waitedMs >= warnThresholdMs) {
                    logger.warn(
                        "[{}] 消息发送限流累计等待 {}ms，发送速率可能持续超过配额（perSecond={} burst={}）",
                        label, waitedMs, perSecond, burst,
                    )
                }
                return
            }
            delay(sleepMs)
            waitedMs += sleepMs
        }
    }

    /** 按经过的时间补充令牌，封顶到 [capacity]。必须在 [mutex] 内调用。 */
    private fun refill() {
        val now = nowMs()
        val elapsed = now - lastRefillMs
        if (elapsed <= 0) return
        tokens = (tokens + elapsed * ratePerMs).coerceAtMost(capacity)
        lastRefillMs = now
    }
}
