package top.zoyn.xkbot.core.scheduler

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.scheduler.TaskHandle
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration

/**
 * 基于 [CoroutineScope] 的简单调度器。
 *
 * 一次性任务用 `delay + launch`，周期任务通过 while-loop 驱动。
 * 取消任务即取消对应 [Job]，会立即停止。
 *
 * 异常隔离: [block] 抛出的非取消异常会被捕获并记日志，**不会**让任务 Job 失败终止。
 * 这对 [repeat] 尤其关键——否则一次偶发异常就会让周期任务永久停摆（且无日志）。
 * [CancellationException] 照常向上传播，保证 [cancel] / 作用域取消能正常停止任务。
 */
public class CoroutineScheduler(
    private val scope: CoroutineScope,
) : Scheduler {

    private val logger = LoggerFactory.getLogger(CoroutineScheduler::class.java)

    override fun schedule(delay: Duration, block: suspend () -> Unit): TaskHandle {
        val job = scope.launch {
            delay(delay)
            runCatchingCancellable(block)
        }
        return JobTaskHandle(job)
    }

    override fun repeat(initialDelay: Duration, period: Duration, block: suspend () -> Unit): TaskHandle {
        val job = scope.launch {
            delay(initialDelay)
            while (isActive) {
                runCatchingCancellable(block)
                delay(period)
            }
        }
        return JobTaskHandle(job)
    }

    override fun run(block: suspend () -> Unit): TaskHandle {
        val job = scope.launch { runCatchingCancellable(block) }
        return JobTaskHandle(job)
    }

    /**
     * 执行 [block]，吞掉非取消异常（记日志），让 [CancellationException] 继续传播。
     * 周期任务靠这个保证单次失败不终止整个循环。
     */
    private suspend fun runCatchingCancellable(block: suspend () -> Unit) {
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            logger.warn("调度任务执行异常（已隔离，不影响后续周期）: {}", t.message, t)
        }
    }

    private class JobTaskHandle(private val job: Job) : TaskHandle {
        override val isActive: Boolean get() = job.isActive
        override fun cancel() = job.cancel()
    }
}
