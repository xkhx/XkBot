package top.zoyn.xkbot.cooldown.strategies

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 经典令牌桶。
 *
 * - 容量 [capacity]、补充速率 = `capacity / windowMs` 个 / 毫秒。
 * - 内部维护浮点 `tokens` 与 `lastRefillMs`，每次 acquire 之前先按时间差补充。
 *
 * 与 [FixedWindowBucket] 的差异: 连续平滑、不会出现"跨窗瞬间清零再爆发"。
 */
internal class TokenBucketImpl(
    private val capacity: Int,
    windowMs: Long,
) : CooldownBucket {

    init {
        require(capacity >= 1) { "capacity 必须 >= 1" }
        require(windowMs > 0) { "windowMs 必须 > 0" }
    }

    private val refillPerMs: Double = capacity.toDouble() / windowMs.toDouble()
    private val msPerToken: Double = windowMs.toDouble() / capacity.toDouble()

    private val lock = ReentrantLock()
    private var tokens: Double = capacity.toDouble()
    private var lastRefillMs: Long = System.currentTimeMillis()

    override fun peek(now: Long): Boolean = lock.withLock {
        // 模拟 refill 但不写回；仅用读
        val delta = now - lastRefillMs
        val effective = if (delta > 0) {
            (tokens + delta * refillPerMs).coerceAtMost(capacity.toDouble())
        } else {
            tokens
        }
        effective >= 1.0
    }

    override fun tryAcquire(now: Long): Boolean = lock.withLock {
        refill(now)
        if (tokens >= 1.0) {
            tokens -= 1.0
            true
        } else {
            false
        }
    }

    override fun remainMs(now: Long): Long = lock.withLock {
        refill(now)
        if (tokens >= 1.0) return 0
        val deficit = 1.0 - tokens
        val ms = (deficit * msPerToken).toLong()
        ms.coerceAtLeast(0)
    }

    private fun refill(now: Long) {
        val delta = now - lastRefillMs
        if (delta <= 0) return
        tokens = (tokens + delta * refillPerMs).coerceAtMost(capacity.toDouble())
        lastRefillMs = now
    }
}
