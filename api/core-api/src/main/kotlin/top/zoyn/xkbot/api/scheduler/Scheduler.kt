package top.zoyn.xkbot.api.scheduler

import kotlin.time.Duration

/**
 * 协程调度器。
 *
 * 实现见 `core-impl` 模块的 `CoroutineScheduler`。
 */
public interface Scheduler {

    /** 延迟若干时间后执行。 */
    public fun schedule(delay: Duration, block: suspend () -> Unit): TaskHandle

    /** 延迟 + 周期执行；首次延迟 [initialDelay]，之后每隔 [period]。 */
    public fun repeat(initialDelay: Duration, period: Duration, block: suspend () -> Unit): TaskHandle

    /** 立刻执行（在调度器作用域里）。 */
    public fun run(block: suspend () -> Unit): TaskHandle
}

/** 调度任务句柄；可取消。 */
public interface TaskHandle {
    public val isActive: Boolean
    public fun cancel()
}
