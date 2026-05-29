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
        val rl = LoginRateLimiter(maxFailuresPerWindow = 1, banThreshold = 0)
        repeat(5) { rl.recordFailure("1.1.1.1") }
        assertTrue(rl.isLimited("1.1.1.1"))
        rl.reset()
        assertFalse(rl.isLimited("1.1.1.1"))
    }

    @Test
    fun `失败累计达阈值触发封禁 recordFailure 返回 true`() {
        val rl = LoginRateLimiter(
            windowMillis = 60_000,
            maxFailuresPerWindow = 100, // 抬高窗口上限，单独验证封禁逻辑
            banThreshold = 5,
            banDurationMillis = 10 * 60_000L,
        )
        var bannedSignal = false
        repeat(5) { bannedSignal = rl.recordFailure("9.9.9.9") }
        assertTrue(bannedSignal, "第 5 次失败应刚好触发封禁并返回 true")
        assertTrue(rl.isBanned("9.9.9.9"))
        assertTrue(rl.isLimited("9.9.9.9"), "封禁期内 isLimited 为 true")
    }

    @Test
    fun `封禁到期后自动解封`() {
        var now = 1000L
        val rl = LoginRateLimiter(
            windowMillis = 60_000,
            maxFailuresPerWindow = 100,
            banThreshold = 3,
            banDurationMillis = 5 * 60_000L,
            clock = { now },
        )
        repeat(3) { rl.recordFailure("8.8.8.8") }
        assertTrue(rl.isBanned("8.8.8.8"))

        // 推进超过封禁时长
        now += 5 * 60_000L + 1
        assertFalse(rl.isBanned("8.8.8.8"), "封禁到期应自动解封")
        assertFalse(rl.isLimited("8.8.8.8"))
    }

    @Test
    fun `banThreshold 为 0 时不启用封禁`() {
        val rl = LoginRateLimiter(
            windowMillis = 60_000,
            maxFailuresPerWindow = 100,
            banThreshold = 0,
        )
        repeat(50) {
            assertFalse(rl.recordFailure("7.7.7.7"), "banThreshold=0 永不触发封禁")
        }
        assertFalse(rl.isBanned("7.7.7.7"))
    }

    @Test
    fun `封禁期内重复失败不重复返回 true`() {
        val rl = LoginRateLimiter(
            maxFailuresPerWindow = 100,
            banThreshold = 3,
        )
        val signals = (1..6).map { rl.recordFailure("6.6.6.6") }
        // 只有第 3 次（跨过阈值那次）返回 true，之后封禁期内都 false
        assertEquals(1, signals.count { it }, "封禁信号只应触发一次")
    }
}
