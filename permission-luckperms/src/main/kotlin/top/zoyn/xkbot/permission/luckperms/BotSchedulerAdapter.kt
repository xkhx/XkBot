package top.zoyn.xkbot.permission.luckperms

import me.lucko.luckperms.common.plugin.scheduler.SchedulerAdapter
import me.lucko.luckperms.common.plugin.scheduler.SchedulerTask
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * LuckPerms [SchedulerAdapter] 的 XkBot 实现。
 *
 * 设计：
 * - `async()`：使用 cached thread pool（延迟 60s 回收），命名 `xkbot-lp-async-N`。
 * - `sync()`：QQ Bot 没有"主线程"概念；退化为与 [async] 同一执行器，等价 LP standalone 的处理。
 * - `asyncLater` / `asyncRepeating`：使用单线程 [ScheduledExecutorService] 触发，
 *   实际任务交给 [async] 执行，避免长任务阻塞调度线程。
 *
 * 阶段 1（M6a）下仅在 `LuckPermsPermissionProvider.stop()` 调用 [shutdownExecutor] /
 * [shutdownScheduler]；LP 自身的 plugin enable / disable 在阶段 6b 接入后才会
 * 通过 LP 内部代码触发这些方法。
 */
internal class BotSchedulerAdapter : SchedulerAdapter {

    private val workerCounter = AtomicInteger(0)
    private val schedulerCounter = AtomicInteger(0)

    private val worker: ThreadPoolExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "xkbot-lp-async-${workerCounter.incrementAndGet()}").apply {
            isDaemon = true
        }
    } as ThreadPoolExecutor

    private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "xkbot-lp-scheduler-${schedulerCounter.incrementAndGet()}").apply {
            isDaemon = true
        }
    }

    /**
     * 让调度线程把任务移交到 [worker]，与 LP `StandaloneSchedulerAdapter` 一致。
     * key 用 [SchedulerTask] 实例本身，记录 cancel 时需要终止的 future。
     */
    private val scheduledFutures = ConcurrentHashMap<SchedulerTask, ScheduledFuture<*>>()

    override fun async(): Executor = worker

    override fun sync(): Executor = worker

    override fun asyncLater(task: Runnable, delay: Long, unit: TimeUnit): SchedulerTask {
        val handle = SchedulerTaskHandle()
        val future = scheduler.schedule({ worker.execute(task) }, delay, unit)
        scheduledFutures[handle] = future
        handle.future = future
        return handle
    }

    override fun asyncRepeating(task: Runnable, interval: Long, unit: TimeUnit): SchedulerTask {
        val handle = SchedulerTaskHandle()
        val future = scheduler.scheduleAtFixedRate({ worker.execute(task) }, interval, interval, unit)
        scheduledFutures[handle] = future
        handle.future = future
        return handle
    }

    override fun shutdownScheduler() {
        scheduler.shutdownNow()
        scheduledFutures.values.forEach { it.cancel(false) }
        scheduledFutures.clear()
    }

    override fun shutdownExecutor() {
        worker.shutdown()
        runCatching { worker.awaitTermination(5, TimeUnit.SECONDS) }
        if (!worker.isTerminated) {
            worker.shutdownNow()
        }
    }

    private inner class SchedulerTaskHandle : SchedulerTask {
        @Volatile
        var future: ScheduledFuture<*>? = null

        override fun cancel() {
            future?.cancel(false)
            scheduledFutures.remove(this)
        }
    }
}
