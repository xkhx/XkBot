package top.zoyn.xkbot.cooldown

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration

/**
 * 简单令牌桶冷却。
 *
 * - 每个 [Key] 有独立 [TokenBucket]，通过 Caffeine 自动过期 + LRU。
 * - [tryAcquire] 成功返回 true 并消耗一个令牌；否则返回 false 并在 [onCooling] 通知。
 *
 * 持久化（跨重启）走 KV 存储版本留待二期。
 */
public class TokenBucketCooldown(
    public val name: String,
    public val window: Duration,
    public val capacity: Int,
    public val onCooling: ((key: Any, remainMs: Long) -> Unit)? = null,
) {

    private val cache: Cache<Any, TokenBucket> = Caffeine.newBuilder()
        .expireAfterAccess(java.time.Duration.ofMillis(window.inWholeMilliseconds * 4))
        .maximumSize(10_000)
        .build()

    public fun tryAcquire(key: Any): Boolean {
        val now = System.currentTimeMillis()
        val bucket = cache.get(key) { TokenBucket(capacity, now) }
        return bucket.tryAcquire(now, window.inWholeMilliseconds, capacity).also { ok ->
            if (!ok) onCooling?.invoke(key, bucket.remainMs(now, window.inWholeMilliseconds))
        }
    }

    /** 仅用于测试：重置某个 key 的桶。 */
    public fun reset(key: Any) {
        cache.invalidate(key)
    }
}

/**
 * 令牌桶。基于固定窗口刷新（与 PLAN 描述一致），简单可控。
 */
internal class TokenBucket(initial: Int, startedAt: Long) {
    private val remaining = AtomicLong(initial.toLong())
    private val windowStart = AtomicLong(startedAt)

    fun tryAcquire(now: Long, windowMs: Long, capacity: Int): Boolean {
        val start = windowStart.get()
        if (now - start >= windowMs) {
            windowStart.set(now)
            remaining.set(capacity.toLong())
        }
        while (true) {
            val current = remaining.get()
            if (current <= 0) return false
            if (remaining.compareAndSet(current, current - 1)) return true
        }
    }

    fun remainMs(now: Long, windowMs: Long): Long {
        val elapsed = now - windowStart.get()
        return (windowMs - elapsed).coerceAtLeast(0)
    }
}
