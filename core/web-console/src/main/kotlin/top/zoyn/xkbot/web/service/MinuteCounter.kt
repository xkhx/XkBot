package top.zoyn.xkbot.web.service

/**
 * 按分钟分桶的滑动窗口计数器（环形数组，[windowMinutes] 个桶）。线程安全。
 *
 * 读取时只汇总未过期的桶，写入时遇到旧桶先清零，内存占用固定。
 *
 * @param windowMinutes 窗口长度（分钟），如 60 = 近 1 小时、1440 = 近 24 小时
 * @param clock 毫秒时钟，测试可注入
 */
public class MinuteCounter(
    private val windowMinutes: Int,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    init {
        require(windowMinutes > 0) { "windowMinutes 必须为正数" }
    }

    private val counts = LongArray(windowMinutes)
    private val stamps = LongArray(windowMinutes) { -1L }

    /** 在 [atMillis]（默认当前时间）所在分钟计数 +[delta]。早于窗口的时间点忽略。 */
    @Synchronized
    public fun increment(atMillis: Long = clock(), delta: Long = 1L) {
        val minute = atMillis / 60_000L
        if (clock() / 60_000L - minute >= windowMinutes) return
        val idx = Math.floorMod(minute, windowMinutes.toLong()).toInt()
        if (stamps[idx] != minute) {
            stamps[idx] = minute
            counts[idx] = 0
        }
        counts[idx] += delta
    }

    /** 窗口内的总数。 */
    @Synchronized
    public fun sum(): Long {
        val minute = clock() / 60_000L
        var total = 0L
        for (i in 0 until windowMinutes) {
            val stamp = stamps[i]
            if (stamp >= 0 && minute - stamp in 0 until windowMinutes) total += counts[i]
        }
        return total
    }
}

/**
 * 日志级别计数（总览 `logs.warn1h` / `logs.error1h` 与「ERROR 日志」检查规则）。
 *
 * 由 [MemoryLogAppender] 对每条日志调用 [record]；与 [LogStreamService.instance] 一样是进程级单例，
 * 因为 logback appender 比 Web 控制台更早创建。
 */
public class LogLevelStats(clock: () -> Long = System::currentTimeMillis) {
    private val warn = MinuteCounter(60, clock)
    private val error = MinuteCounter(60, clock)

    public fun record(level: String, atMillis: Long) {
        when (level) {
            "WARN" -> warn.increment(atMillis)
            "ERROR" -> error.increment(atMillis)
        }
    }

    public val warn1h: Long get() = warn.sum()
    public val error1h: Long get() = error.sum()

    public companion object {
        public val instance: LogLevelStats = LogLevelStats()
    }
}

/**
 * 插件运行异常计数（`PluginErrorEvent`，近 1 小时，按插件 id）。由 app 侧订阅事件总线后调用 [record]。
 *
 * 拿不到所属插件时 id 为 `<listener>` / `<runtime>`，同样计入总数。
 */
public class PluginErrorStats(private val clock: () -> Long = System::currentTimeMillis) {
    private val byPlugin = java.util.concurrent.ConcurrentHashMap<String, MinuteCounter>()

    public fun record(pluginId: String, atMillis: Long = clock()) {
        // id 种类有限（插件数 + 两个占位符）；防御异常输入撑爆 map
        if (byPlugin.size > 512 && !byPlugin.containsKey(pluginId)) return
        byPlugin.computeIfAbsent(pluginId) { MinuteCounter(60, clock) }.increment(atMillis)
    }

    /** 近 1 小时各插件的异常次数（只含 > 0 的项）。 */
    public fun byPlugin1h(): Map<String, Int> =
        byPlugin.mapValues { it.value.sum().toInt() }.filterValues { it > 0 }

    public fun total1h(): Int = byPlugin1h().values.sum()
}
