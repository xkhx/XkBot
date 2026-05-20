package top.zoyn.xkbot.cooldown.strategies

import java.util.ArrayDeque
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 滑动窗口桶。
 *
 * - 维护最近 [capacity] 次 acquire 的时间戳队列。
 * - 每次 [tryAcquire] 先把过期（now - t >= windowMs）的从队首丢弃，再判断队列大小。
 *
 * 适合"严格 N 次/M 秒"语义；状态量随 capacity 增长，不适合极大 capacity。
 */
internal class SlidingWindowBucket(
    private val capacity: Int,
    private val windowMs: Long,
) : CooldownBucket {

    init {
        require(capacity >= 1) { "capacity 必须 >= 1" }
        require(windowMs > 0) { "windowMs 必须 > 0" }
    }

    private val lock = ReentrantLock()
    private val timestamps: ArrayDeque<Long> = ArrayDeque(capacity)

    override fun peek(now: Long): Boolean = lock.withLock {
        evictExpired(now)
        timestamps.size < capacity
    }

    override fun tryAcquire(now: Long): Boolean = lock.withLock {
        evictExpired(now)
        if (timestamps.size < capacity) {
            timestamps.addLast(now)
            true
        } else {
            false
        }
    }

    override fun remainMs(now: Long): Long = lock.withLock {
        evictExpired(now)
        if (timestamps.size < capacity) return 0
        val oldest = timestamps.peekFirst() ?: return 0
        val expireAt = oldest + windowMs
        (expireAt - now).coerceAtLeast(0)
    }

    private fun evictExpired(now: Long) {
        while (true) {
            val head = timestamps.peekFirst() ?: return
            if (now - head >= windowMs) timestamps.pollFirst() else return
        }
    }
}
