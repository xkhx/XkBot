package top.zoyn.xkbot.cooldown.strategies

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SlidingWindowBucketTest {

    @Test
    fun `满桶后拒绝最旧 acquire 过期可继续`() {
        val bucket = SlidingWindowBucket(capacity = 3, windowMs = 1_000L)
        assertTrue(bucket.tryAcquire(0L))
        assertTrue(bucket.tryAcquire(100L))
        assertTrue(bucket.tryAcquire(200L))
        // 满桶
        assertFalse(bucket.tryAcquire(300L))
        // t=1_000 时第一个 t=0 的过期被淘汰，可再 acquire
        assertTrue(bucket.tryAcquire(1_000L))
    }

    @Test
    fun `remainMs 等于最旧时间戳到窗口结束的剩余`() {
        val bucket = SlidingWindowBucket(capacity = 1, windowMs = 1_000L)
        bucket.tryAcquire(500L)
        // now=600 → 最旧 500 + 1000 = 1500，剩 900
        assertTrue(bucket.remainMs(600L) in 800L..1_000L)
    }
}
