package top.zoyn.xkbot.cooldown.strategies

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TokenBucketImplTest {

    @Test
    fun `满桶可消耗到 0 后拒绝`() {
        val bucket = TokenBucketImpl(capacity = 3, windowMs = 1_000L)
        // 由于初始时间戳取自 System.currentTimeMillis()，连续 acquire 不会触发 refill
        repeat(3) { assertTrue(bucket.tryAcquire(System.currentTimeMillis())) }
        assertFalse(bucket.tryAcquire(System.currentTimeMillis()))
    }

    @Test
    fun `按速率连续补充`() {
        val bucket = TokenBucketImpl(capacity = 4, windowMs = 1_000L)
        val t0 = System.currentTimeMillis() + 60_000L  // 选个未来时间，确保 > 构造时 lastRefillMs
        // 把 4 个 token 用完
        bucket.tryAcquire(t0)
        bucket.tryAcquire(t0)
        bucket.tryAcquire(t0)
        bucket.tryAcquire(t0)
        assertFalse(bucket.tryAcquire(t0))
        // 250ms 后应至少补 1 个
        assertTrue(bucket.tryAcquire(t0 + 250L))
        // 立刻再来不该有
        assertFalse(bucket.tryAcquire(t0 + 250L))
    }

    @Test
    fun `补充不超过 capacity`() {
        val bucket = TokenBucketImpl(capacity = 2, windowMs = 1_000L)
        val t0 = 5_000L
        bucket.tryAcquire(t0)
        bucket.tryAcquire(t0)
        // 远超一个窗口，仍最多 capacity
        bucket.tryAcquire(t0 + 10_000L)
        bucket.tryAcquire(t0 + 10_000L)
        assertFalse(bucket.tryAcquire(t0 + 10_000L))
    }
}
