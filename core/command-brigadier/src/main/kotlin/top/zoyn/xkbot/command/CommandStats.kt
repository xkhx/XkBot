package top.zoyn.xkbot.command

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 命令执行统计收集器。
 *
 * 线程安全，记录每个命令（顶层 literal 名）的调用次数和最后执行时间。
 * 支持通过 [Persistence] 接口注入持久化能力，启动时加载、定期/关停时保存。
 */
public object CommandStats {

    private val stats = ConcurrentHashMap<String, CommandStat>()

    @Volatile
    private var persistence: Persistence? = null

    @Volatile
    private var dirty = false

    /**
     * 持久化接口。由外部（如 app 模块）注入实现。
     */
    public interface Persistence {
        /** 加载已保存的统计数据。 */
        public suspend fun load(): Map<String, Pair<Long, Long>>

        /** 保存当前统计数据。 */
        public suspend fun save(data: Map<String, Pair<Long, Long>>)
    }

    /** 注入持久化实现并加载历史数据。 */
    public suspend fun init(persistence: Persistence) {
        this.persistence = persistence
        val saved = persistence.load()
        for ((name, pair) in saved) {
            stats.computeIfAbsent(name) { CommandStat() }.apply {
                count.set(pair.first)
                lastExecutedAt.set(pair.second)
            }
        }
    }

    /** 记录一次命令执行。 */
    public fun record(command: String) {
        stats.computeIfAbsent(command) { CommandStat() }.apply {
            count.incrementAndGet()
            lastExecutedAt.set(System.currentTimeMillis())
        }
        dirty = true
    }

    /** 获取所有统计数据的快照，按调用次数降序。 */
    public fun snapshot(): List<CommandStatEntry> =
        stats.entries
            .map { (name, stat) -> CommandStatEntry(name, stat.count.get(), stat.lastExecutedAt.get()) }
            .sortedByDescending { it.count }

    /** 获取总执行次数。 */
    public fun totalCount(): Long = stats.values.sumOf { it.count.get() }

    /** 如果有变更则刷盘。适合定时调用。 */
    public suspend fun flush() {
        if (!dirty) return
        dirty = false
        val p = persistence ?: return
        val data = stats.entries.associate { (name, stat) ->
            name to (stat.count.get() to stat.lastExecutedAt.get())
        }
        p.save(data)
    }

    /** 清空统计。 */
    public fun clear() {
        stats.clear()
        dirty = true
    }

    private class CommandStat {
        val count = AtomicLong(0)
        val lastExecutedAt = AtomicLong(0)
    }
}

/**
 * 单条命令的统计快照。
 */
public data class CommandStatEntry(
    /** 命令名（顶层 literal）。 */
    val command: String,
    /** 累计调用次数。 */
    val count: Long,
    /** 最后执行时间（毫秒时间戳）。 */
    val lastExecutedAt: Long,
)
