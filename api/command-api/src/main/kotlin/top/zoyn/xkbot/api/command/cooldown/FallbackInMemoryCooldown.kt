package top.zoyn.xkbot.api.command.cooldown

import top.zoyn.xkbot.api.command.CommandSource
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 默认内存实现，仅供 [CooldownFactory] 在没有外部 install 时兜底，比如: 
 * - 插件单元测试不启动框架；
 * - 框架启动早期还没 attach 实现层时被调用。
 *
 * 行为: 仅支持 [CooldownStrategy.FIXED_WINDOW]；其它策略与 `persistent=true` 拒绝。
 * 复杂场景请用 `core:cooldown-impl` 提供的 Caffeine 实现。
 */
internal class FallbackInMemoryCooldown(
    private val spec: CooldownSpec,
) : Cooldown {

    init {
        require(spec.strategy == CooldownStrategy.FIXED_WINDOW) {
            "fallback Cooldown 仅支持 FIXED_WINDOW；策略 ${spec.strategy} 需要 core:cooldown-impl 启用。"
        }
        require(!spec.persistent) {
            "fallback Cooldown 不支持持久化；请确认框架已正确启动并装入 core:cooldown-impl。"
        }
        require(spec.capacity >= 1) { "capacity 必须 >= 1，当前 ${spec.capacity}" }
        require(spec.window.inWholeMilliseconds > 0) { "window 必须 > 0，当前 ${spec.window}" }
    }

    override val name: String = spec.name

    private val buckets = ConcurrentHashMap<CooldownKey, Bucket>()

    override suspend fun peek(source: CommandSource): Long {
        val key = spec.keyExtractor(source)
        val bucket = buckets.computeIfAbsent(key) { Bucket(spec.capacity, System.currentTimeMillis()) }
        val now = System.currentTimeMillis()
        val windowMs = spec.window.inWholeMilliseconds
        return if (bucket.peek(now, windowMs)) 0L else bucket.remainMs(now, windowMs)
    }

    override suspend fun commit(source: CommandSource) {
        val key = spec.keyExtractor(source)
        val bucket = buckets.computeIfAbsent(key) { Bucket(spec.capacity, System.currentTimeMillis()) }
        val now = System.currentTimeMillis()
        val windowMs = spec.window.inWholeMilliseconds
        bucket.tryAcquire(now, windowMs, spec.capacity)
    }

    override suspend fun tryAcquire(source: CommandSource): CooldownAcquireResult {
        val key = spec.keyExtractor(source)
        val bucket = buckets.computeIfAbsent(key) { Bucket(spec.capacity, System.currentTimeMillis()) }
        val now = System.currentTimeMillis()
        val windowMs = spec.window.inWholeMilliseconds
        val acquired = bucket.tryAcquire(now, windowMs, spec.capacity)
        if (acquired) return CooldownAcquireResult.Acquired
        val remain = bucket.remainMs(now, windowMs)
        var handled = false
        spec.coolingHandler?.let { handler ->
            runCatching { handler.invoke(source, remain) }
                .onSuccess { handled = true }
        }
        return CooldownAcquireResult.Cooling(remain, handled)
    }

    override fun resetAll() {
        buckets.clear()
    }

    override fun resetKey(keyEncoded: String): Boolean {
        // buckets 以 CooldownKey 为 map key；按 encoded 字符串匹配后移除
        val target = buckets.keys.firstOrNull { it.encoded() == keyEncoded } ?: return false
        return buckets.remove(target) != null
    }

    override fun activeEntries(now: Long): List<CooldownEntry> {
        val windowMs = spec.window.inWholeMilliseconds
        return buckets.entries.mapNotNull { (key, bucket) ->
            val remain = bucket.remainMs(now, windowMs)
            // peek=false（无额度）且窗口未过 → 该桶仍在冷却；remain 是剩余窗口时间
            if (bucket.peek(now, windowMs)) {
                null
            } else {
                CooldownEntry(keyEncoded = key.encoded(), remainMillis = remain)
            }
        }
    }

    private class Bucket(initial: Int, startedAt: Long) {
        private val remaining = AtomicLong(initial.toLong())
        private val windowStart = AtomicLong(startedAt)

        fun peek(now: Long, windowMs: Long): Boolean {
            val start = windowStart.get()
            if (now - start >= windowMs) return true
            return remaining.get() > 0
        }

        fun tryAcquire(now: Long, windowMs: Long, capacity: Int): Boolean {
            val start = windowStart.get()
            if (now - start >= windowMs) {
                windowStart.set(now)
                remaining.set(capacity.toLong())
            }
            while (true) {
                val current = remaining.get()
                if (current <= 0) return false
                if (remaining.compareAndSet(current, current - 1)) return true
            }
        }

        fun remainMs(now: Long, windowMs: Long): Long {
            val elapsed = now - windowStart.get()
            return (windowMs - elapsed).coerceAtLeast(0)
        }
    }
}
