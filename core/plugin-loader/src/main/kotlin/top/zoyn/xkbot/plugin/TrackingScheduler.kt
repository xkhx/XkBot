package top.zoyn.xkbot.plugin

import top.zoyn.xkbot.api.plugin.PluginResourceScope
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.scheduler.TaskHandle
import kotlin.time.Duration

/**
 * 交给插件的 [Scheduler] 包装：周期任务（[repeat]）的句柄自动登记到插件资源表（kind = `task`），
 * 插件卸载时随 `closeAll` 一起取消，避免卸载后任务继续跑、拖住 PluginClassLoader。
 *
 * 一次性任务（[schedule] / [run]）跑完即结束，不登记：资源表没有「完成即移除」机制，
 * 登记会让条目无限增长。插件自己调用 `handle.cancel()` 后再被 closeAll 取消一次也无害。
 */
internal class TrackingScheduler(
    private val delegate: Scheduler,
    private val scope: PluginResourceScope,
) : Scheduler {
    override fun schedule(delay: Duration, block: suspend () -> Unit): TaskHandle =
        delegate.schedule(delay, block)

    override fun repeat(initialDelay: Duration, period: Duration, block: suspend () -> Unit): TaskHandle {
        val handle = delegate.repeat(initialDelay, period, block)
        scope.track(AutoCloseable { handle.cancel() }, PluginResourceScope.KIND_TASK)
        return handle
    }

    override fun run(block: suspend () -> Unit): TaskHandle = delegate.run(block)
}
