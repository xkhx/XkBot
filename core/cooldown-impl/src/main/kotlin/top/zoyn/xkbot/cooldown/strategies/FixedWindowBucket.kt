package top.zoyn.xkbot.cooldown.strategies

import java.util.concurrent.atomic.AtomicLong

/**
 * 通用桶接口。
 *
 * - [peek] 只读地判断当前是否可获取一个名额，**不消费**额度，用于 predict 阶段。
 * - [tryAcquire] 尝试消耗一个名额，成功返回 true；用于 commit 阶段。
 * - [remainMs] 命中失败时计算还需等待多久。
 * - [snapshot] / [restore] 仅 [FixedWindowBucket] 实现，用于 KV 持久化；其它策略调用会抛 [UnsupportedOperationException]。
 */
internal interface CooldownBucket {
    fun peek(now: Long): Boolean
    fun tryAcquire(now: Long): Boolean
    fun remainMs(now: Long): Long
}

/** 仅 FixedWindow 支持的快照协议。 */
internal interface SnapshotableBucket : CooldownBucket {
    fun snapshot(): FixedWindowSnapshot
    fun restore(snapshot: FixedWindowSnapshot)
}

/**
 * 固定窗口桶。窗口过期后整体重置 [remaining] = [capacity]。
 *
 * 状态精简（windowStart + remaining），便于序列化为 KV。
 */
internal class FixedWindowBucket(
    private val capacity: Int,
    private val windowMs: Long,
    initialStart: Long = System.currentTimeMillis(),
) : SnapshotableBucket {

    private val remaining = AtomicLong(capacity.toLong())
    private val windowStart = AtomicLong(initialStart)

    override fun peek(now: Long): Boolean {
        val start = windowStart.get()
        // 跨窗口: 已过期的视为下一窗的满额，可获取
        if (now - start >= windowMs) return true
        return remaining.get() > 0
    }

    override fun tryAcquire(now: Long): Boolean {
        val start = windowStart.get()
        if (now - start >= windowMs) {
            // 跨窗口；CAS 抢占重置权，避免并发下两次重置
            if (windowStart.compareAndSet(start, now)) {
                remaining.set(capacity.toLong())
            }
        }
        while (true) {
            val current = remaining.get()
            if (current <= 0) return false
            if (remaining.compareAndSet(current, current - 1)) return true
        }
    }

    override fun remainMs(now: Long): Long {
        val elapsed = now - windowStart.get()
        return (windowMs - elapsed).coerceAtLeast(0)
    }

    override fun snapshot(): FixedWindowSnapshot =
        FixedWindowSnapshot(windowStart.get(), remaining.get().toInt())

    override fun restore(snapshot: FixedWindowSnapshot) {
        windowStart.set(snapshot.windowStartMs)
        remaining.set(snapshot.remaining.toLong())
    }
}
