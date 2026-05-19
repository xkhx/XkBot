package top.zoyn.xkbot.cooldown.strategies

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FixedWindowBucketTest {

    @Test
    fun `满桶到过桶到跨窗`() {
        val bucket = FixedWindowBucket(capacity = 2, windowMs = 1_000L, initialStart = 0L)
        // 同一窗口内 acquire 两次成功，第三次失败
        assertTrue(bucket.tryAcquire(0L))
        assertTrue(bucket.tryAcquire(100L))
        assertFalse(bucket.tryAcquire(200L))
        // 跨窗后重置
        assertTrue(bucket.tryAcquire(1_000L))
    }

    @Test
    fun `remainMs 是窗口结束剩余毫秒`() {
        val bucket = FixedWindowBucket(capacity = 1, windowMs = 1_000L, initialStart = 0L)
        bucket.tryAcquire(0L)
        assertEquals(900L, bucket.remainMs(100L))
        // 跨窗后 remainMs 至少为 0
        assertEquals(0L, bucket.remainMs(2_000L))
    }

    @Test
    fun `snapshot 与 restore 往返一致`() {
        val bucket = FixedWindowBucket(capacity = 5, windowMs = 1_000L, initialStart = 100L)
        bucket.tryAcquire(150L)
        bucket.tryAcquire(150L)
        val snap = bucket.snapshot()
        assertEquals(100L, snap.windowStartMs)
        assertEquals(3, snap.remaining)

        val restored = FixedWindowBucket(capacity = 5, windowMs = 1_000L)
        restored.restore(snap)
        assertEquals(snap, restored.snapshot())
    }
}
