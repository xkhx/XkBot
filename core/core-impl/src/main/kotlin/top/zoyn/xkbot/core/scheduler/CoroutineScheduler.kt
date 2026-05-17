package top.zoyn.xkbot.core.scheduler

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.scheduler.TaskHandle
import kotlin.time.Duration

/**
 * 基于 [CoroutineScope] 的简单调度器。
 *
 * 一次性任务用 `delay + launch`，周期任务通过 while-loop 驱动。
 * 取消任务即取消对应 [Job]，会立即停止。
 */
public class CoroutineScheduler(
    private val scope: CoroutineScope,
) : Scheduler {

    override fun schedule(delay: Duration, block: suspend () -> Unit): TaskHandle {
        val job = scope.launch {
            delay(delay)
            block()
        }
        return JobTaskHandle(job)
    }

    override fun repeat(initialDelay: Duration, period: Duration, block: suspend () -> Unit): TaskHandle {
        val job = scope.launch {
            delay(initialDelay)
            while (isActive) {
                block()
                delay(period)
            }
        }
        return JobTaskHandle(job)
    }

    override fun run(block: suspend () -> Unit): TaskHandle {
        val job = scope.launch { block() }
        return JobTaskHandle(job)
    }

    private class JobTaskHandle(private val job: Job) : TaskHandle {
        override val isActive: Boolean get() = job.isActive
        override fun cancel() = job.cancel()
    }
}
