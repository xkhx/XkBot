package top.zoyn.xkbot.web.auth

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LoginRateLimiterTest {

    @Test
    fun `窗口内 maxFailures 内不限流`() {
        val rl = LoginRateLimiter(windowMillis = 60_000, maxFailuresPerWindow = 3)
        repeat(3) { rl.recordFailure("1.1.1.1") }
        assertFalse(rl.isLimited("1.1.1.1"), "刚好达到上限不算超限（>= 才算）")
        assertEquals(3, rl.currentCount("1.1.1.1"))
    }

    @Test
    fun `第 N+1 次失败后开始限流`() {
        val rl = LoginRateLimiter(windowMillis = 60_000, maxFailuresPerWindow = 3)
        repeat(4) { rl.recordFailure("1.1.1.1") }
        assertTrue(rl.isLimited("1.1.1.1"), "第 4 次失败后应限流")
    }

    @Test
    fun `不同 IP 互不影响`() {
        val rl = LoginRateLimiter(windowMillis = 60_000, maxFailuresPerWindow = 3)
        repeat(10) { rl.recordFailure("1.1.1.1") }
        rl.recordFailure("2.2.2.2")
        assertTrue(rl.isLimited("1.1.1.1"))
        assertFalse(rl.isLimited("2.2.2.2"))
    }

    @Test
    fun `窗口翻页后计数重置`() {
        var now = 1000L
        val rl = LoginRateLimiter(
            windowMillis = 60_000,
            maxFailuresPerWindow = 3,
            clock = { now },
        )
        repeat(5) { rl.recordFailure("1.1.1.1") }
        assertTrue(rl.isLimited("1.1.1.1"))

        // 推进到下一个窗口
        now += 60_001
        assertFalse(rl.isLimited("1.1.1.1"), "新窗口应自动重置")
        assertEquals(0, rl.currentCount("1.1.1.1"))

        // 重置后又能记 3 条而不限流
        repeat(3) { rl.recordFailure("1.1.1.1") }
        assertFalse(rl.isLimited("1.1.1.1"))
    }

    @Test
    fun `未记录过的 IP 不限流`() {
        val rl = LoginRateLimiter()
        assertFalse(rl.isLimited("never-seen"))
        assertEquals(0, rl.currentCount("never-seen"))
    }

    @Test
    fun `reset 清空所有 bucket`() {
        val rl = LoginRateLimiter(maxFailuresPerWindow = 1)
        repeat(5) { rl.recordFailure("1.1.1.1") }
        assertTrue(rl.isLimited("1.1.1.1"))
        rl.reset()
        assertFalse(rl.isLimited("1.1.1.1"))
    }
}
