package top.zoyn.xkbot.command

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 命令执行统计收集器。
 *
 * 线程安全，记录每个命令（顶层 literal 名）的调用次数、最后执行时间和框架开销耗时。
 * 支持通过 [Persistence] 接口注入持久化能力，启动时加载、定期/关停时保存。
 */
public object CommandStats {

    private val stats = ConcurrentHashMap<String, CommandStat>()

    /** 框架开销耗时采样（全局，不区分命令）。滑动窗口保留最近 1000 次。 */
    private val latencySamples = LongArray(1000)
    private val sampleIndex = AtomicLong(0)
    private val sampleCount = AtomicLong(0)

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

    /** 记录一次框架开销耗时（纳秒）。 */
    public fun recordLatency(nanos: Long) {
        val idx = (sampleIndex.getAndIncrement() % latencySamples.size).toInt()
        latencySamples[idx] = nanos
        sampleCount.incrementAndGet()
    }

    /**
     * 获取框架开销耗时统计快照。
     *
     * @return (平均ms, P95ms, 最大ms)，无采样数据时返回 null
     */
    public fun latencySnapshot(): LatencySnapshot? {
        val count = sampleCount.get().coerceAtMost(latencySamples.size.toLong()).toInt()
        if (count == 0) return null
        val samples = LongArray(count)
        // 复制最近 count 个样本
        val currentIdx = sampleIndex.get()
        for (i in 0 until count) {
            val idx = ((currentIdx - count + i) % latencySamples.size).toInt()
                .let { if (it < 0) it + latencySamples.size else it }
            samples[i] = latencySamples[idx]
        }
        samples.sort()
        val avg = samples.average() / 1_000_000.0
        // P95: 排序后 95% 分位的索引，使用 nearest-rank 方法
        val p95Index = ((count - 1) * 0.95).let { kotlin.math.round(it).toInt() }
            .coerceIn(0, count - 1)
        val p95 = samples[p95Index] / 1_000_000.0
        val max = samples[count - 1] / 1_000_000.0
        return LatencySnapshot(
            avgMs = avg,
            p95Ms = p95,
            maxMs = max,
            sampleCount = count,
        )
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
        val p = persistence ?: return
        val data = stats.entries.associate { (name, stat) ->
            name to (stat.count.get() to stat.lastExecutedAt.get())
        }
        try {
            p.save(data)
            dirty = false
        } catch (t: Throwable) {
            // save 失败，保持 dirty=true 让下次 flush 重试
            throw t
        }
    }

    /** 清空统计。 */
    public fun clear() {
        stats.clear()
        sampleCount.set(0)
        sampleIndex.set(0)
        dirty = true
    }

    /**
     * 合并别名条目到主命令。
     *
     * 用 [aliasResolver] 把每个 stats key 解析为主命令名；如果是别名（resolver 返回非 null），
     * 把它的计数累加到主命令下并删除别名条目。
     *
     * 适合在插件加载完成、所有别名已注册后调用一次，把历史 KV 中残留的别名条目合并掉。
     *
     * @return 合并的别名数量
     */
    public fun mergeAliases(aliasResolver: (String) -> String?): Int {
        var merged = 0
        val keysToRemove = mutableListOf<String>()
        for ((name, stat) in stats) {
            val primary = aliasResolver(name) ?: continue
            if (primary == name) continue
            // 累加到主命令
            val primaryStat = stats.computeIfAbsent(primary) { CommandStat() }
            primaryStat.count.addAndGet(stat.count.get())
            // lastExecutedAt 取较新的
            val aliasLastAt = stat.lastExecutedAt.get()
            primaryStat.lastExecutedAt.updateAndGet { existing -> maxOf(existing, aliasLastAt) }
            keysToRemove += name
            merged++
        }
        for (key in keysToRemove) stats.remove(key)
        if (merged > 0) dirty = true
        return merged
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

/**
 * 框架开销耗时统计快照。
 */
public data class LatencySnapshot(
    /** 平均耗时（毫秒）。 */
    val avgMs: Double,
    /** P95 耗时（毫秒）。 */
    val p95Ms: Double,
    /** 最大耗时（毫秒）。 */
    val maxMs: Double,
    /** 采样数量。 */
    val sampleCount: Int,
)
