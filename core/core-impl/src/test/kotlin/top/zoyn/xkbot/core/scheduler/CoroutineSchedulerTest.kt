package top.zoyn.xkbot.core.scheduler

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

class CoroutineSchedulerTest {

    /** 轮询等待条件成立，最多 [timeoutMs]，避免死等导致测试卡住。 */
    private suspend fun awaitUntil(timeoutMs: Long = 2000, cond: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (cond()) return true
            delay(10)
        }
        return cond()
    }

    @Test
    fun `repeat 中单次异常不终止后续周期`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val scheduler = CoroutineScheduler(scope)
        val runs = AtomicInteger(0)

        val handle = scheduler.repeat(0.milliseconds, 10.milliseconds) {
            val n = runs.incrementAndGet()
            // 前两次故意抛异常：旧实现会让整个周期任务永久终止
            if (n <= 2) throw IllegalStateException("boom #$n")
        }

        // 期望能跑到第 5 次以上，证明异常被隔离、循环继续
        val reached = awaitUntil { runs.get() >= 5 }
        scope.cancel()

        assertTrue(reached, "周期任务应在单次异常后继续执行，实际只跑了 ${runs.get()} 次")
        assertTrue(handle.isActive || runs.get() >= 5, "任务不应因异常而失败终止")
    }

    @Test
    fun `cancel 能正常停止周期任务`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val scheduler = CoroutineScheduler(scope)
        val runs = AtomicInteger(0)

        val handle = scheduler.repeat(0.milliseconds, 10.milliseconds) {
            runs.incrementAndGet()
        }

        awaitUntil { runs.get() >= 2 }
        handle.cancel()
        val countAtCancel = runs.get()
        // 取消后再等一会，计数不应继续增长
        delay(80)
        scope.cancel()

        assertFalse(handle.isActive, "cancel 后任务应不再活跃")
        assertTrue(
            runs.get() - countAtCancel <= 1,
            "cancel 后周期任务应停止（取消瞬间至多再跑一次），countAtCancel=$countAtCancel now=${runs.get()}",
        )
    }

    @Test
    fun `schedule 单次任务异常被隔离不致使作用域崩溃`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val scheduler = CoroutineScheduler(scope)
        val secondRan = AtomicInteger(0)

        scheduler.schedule(0.milliseconds) { throw RuntimeException("boom") }
        // 等第一个任务抛完
        delay(50)
        // 同一作用域再调度一个任务，应当能正常执行（说明作用域没被前一个异常带崩）
        scheduler.schedule(0.milliseconds) { secondRan.incrementAndGet() }

        val ok = awaitUntil { secondRan.get() == 1 }
        scope.cancel()

        assertTrue(ok, "前一个任务异常不应影响后续 schedule 的执行")
    }
}
