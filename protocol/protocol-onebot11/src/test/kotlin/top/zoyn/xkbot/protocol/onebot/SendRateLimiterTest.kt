package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SendRateLimiterTest {

    @Test
    fun `突发容量内连续 acquire 不应明显等待`() = runBlocking {
        val limiter = SendRateLimiter(perSecond = 5.0, burst = 10, label = "t")
        val start = System.currentTimeMillis()
        repeat(10) { limiter.acquire() }
        val elapsed = System.currentTimeMillis() - start
        // 10 次 acquire 都在初始满桶里走，不应 delay；给 50ms 调度宽限
        assertTrue(elapsed < 50, "burst 内 10 次 acquire 不应等待（实际 ${elapsed}ms）")
    }

    @Test
    fun `超出突发后按速率排队`() = runBlocking {
        val limiter = SendRateLimiter(perSecond = 10.0, burst = 5, label = "t")
        val start = System.currentTimeMillis()
        // 用掉 5 个初始令牌 + 第 6 次需要等待一个新令牌（10/s → ~100ms）
        repeat(6) { limiter.acquire() }
        val elapsed = System.currentTimeMillis() - start
        assertTrue(elapsed >= 80, "第 6 次应等待约 100ms（实际 ${elapsed}ms）")
    }

    @Test
    fun `并发 acquire 不超发`() = runBlocking {
        val perSecond = 50.0
        val burst = 10
        val limiter = SendRateLimiter(perSecond = perSecond, burst = burst, label = "t")
        val start = System.currentTimeMillis()
        // 并发 30 次；前 10 个走 burst，后 20 个按 50/s 速率排队（~400ms）
        coroutineScope {
            (1..30).map { async { limiter.acquire() } }.awaitAll()
        }
        val elapsed = System.currentTimeMillis() - start
        assertTrue(elapsed >= 350, "并发 acquire 应受速率约束（实际 ${elapsed}ms）")
    }
}
