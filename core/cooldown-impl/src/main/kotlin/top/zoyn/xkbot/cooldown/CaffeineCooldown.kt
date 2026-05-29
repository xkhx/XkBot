package top.zoyn.xkbot.cooldown

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.cooldown.Cooldown
import top.zoyn.xkbot.api.command.cooldown.CooldownAcquireResult
import top.zoyn.xkbot.api.command.cooldown.CooldownEntry
import top.zoyn.xkbot.api.command.cooldown.CooldownSpec
import top.zoyn.xkbot.api.command.cooldown.CooldownStrategy
import top.zoyn.xkbot.cooldown.strategies.CooldownBucket
import top.zoyn.xkbot.cooldown.strategies.FixedWindowBucket
import top.zoyn.xkbot.cooldown.strategies.SlidingWindowBucket
import top.zoyn.xkbot.cooldown.strategies.SnapshotableBucket
import top.zoyn.xkbot.cooldown.strategies.TokenBucketImpl

/**
 * 完整的 [Cooldown] 实现: Caffeine 自动过期 + 三种策略 + 可选 KV 持久化。
 *
 * 由 [CooldownInstaller] 在框架启动期通过 [top.zoyn.xkbot.api.command.cooldown.CooldownFactory.install]
 * 装入；插件不直接构造。
 */
internal class CaffeineCooldown(
    private val spec: CooldownSpec,
    private val store: PersistentBucketStore? = null,
) : Cooldown {

    init {
        require(spec.capacity >= 1) { "capacity 必须 >= 1，当前 ${spec.capacity}" }
        require(spec.window.inWholeMilliseconds > 0) { "window 必须 > 0，当前 ${spec.window}" }
        if (spec.persistent) {
            require(spec.strategy == CooldownStrategy.FIXED_WINDOW) {
                "persistent=true 仅支持 FIXED_WINDOW 策略，当前 ${spec.strategy}"
            }
            requireNotNull(store) { "persistent=true 需要框架已 attach KeyValueStore" }
        }
    }

    override val name: String = spec.name

    private val logger = LoggerFactory.getLogger("Cooldown.${spec.name}")
    private val windowMs: Long = spec.window.inWholeMilliseconds

    private val cache: Cache<String, CooldownBucket> = Caffeine.newBuilder()
        .expireAfterAccess(java.time.Duration.ofMillis(windowMs * 4))
        .maximumSize(10_000)
        .build()

    /**
     * 每个桶 key 对应的 [Mutex]，给 [commit] 的 peek+扣减重检串行化用。
     *
     * 单独一个 cache 而不是塞进桶里：
     * - 不改 [CooldownBucket] 接口（三种策略实现保持不变）
     * - 与桶 cache 用同样的过期参数，Mutex 随活跃度自动清理，避免长跑下基数膨胀
     *   （和 [PersistentBucketStore.mutexes] 同样的处理思路）
     */
    private val keyMutexes: Cache<String, Mutex> = Caffeine.newBuilder()
        .expireAfterAccess(java.time.Duration.ofMillis(windowMs * 4))
        .maximumSize(10_000)
        .build()

    private fun newBucket(): CooldownBucket = when (spec.strategy) {
        CooldownStrategy.FIXED_WINDOW -> FixedWindowBucket(spec.capacity, windowMs)
        CooldownStrategy.TOKEN_BUCKET -> TokenBucketImpl(spec.capacity, windowMs)
        CooldownStrategy.SLIDING_WINDOW -> SlidingWindowBucket(spec.capacity, windowMs)
    }

    override suspend fun peek(source: CommandSource): Long {
        val keyStr = CooldownKeyEncoder.encode(spec.keyExtractor(source))
        val bucket = cache.get(keyStr) { newBucket() }
        val now = System.currentTimeMillis()
        return if (bucket.peek(now)) 0L else bucket.remainMs(now)
    }

    /**
     * 真正扣减一个额度。在 per-key [Mutex] 内做 peek 重检 + tryAcquire，避免
     * predict-then-commit 两步之间被并发同 key 命令击穿限额。
     *
     * **契约**：调用方应在 [peek] 通过后再 commit。如果 predict 与 commit 之间被另
     * 一个协程抢先扣完，本次 commit 会**静默跳过**（不抛错、不消费），保证不超发。
     */
    override suspend fun commit(source: CommandSource) {
        val keyStr = CooldownKeyEncoder.encode(spec.keyExtractor(source))
        val mutex = keyMutexes.get(keyStr) { Mutex() }
        mutex.withLock {
            val bucket = cache.get(keyStr) { newBucket() }
            val now = System.currentTimeMillis()
            // 重检：mutex 内 peek 再 tryAcquire，避免并发击穿
            if (!bucket.peek(now)) return
            if (bucket.tryAcquire(now)) {
                persistIfNeeded(keyStr, bucket)
            }
        }
    }

    override suspend fun tryAcquire(source: CommandSource): CooldownAcquireResult {
        val keyStr = CooldownKeyEncoder.encode(spec.keyExtractor(source))
        val mutex = keyMutexes.get(keyStr) { Mutex() }
        mutex.withLock {
            val bucket = cache.get(keyStr) { newBucket() }
            val now = System.currentTimeMillis()
            val acquired = bucket.tryAcquire(now)
            if (acquired) {
                persistIfNeeded(keyStr, bucket)
                return CooldownAcquireResult.Acquired
            }
            val remain = bucket.remainMs(now)
            var handled = false
            spec.coolingHandler?.let { handler ->
                runCatching { handler.invoke(source, remain) }
                    .onSuccess { handled = true }
                    .onFailure { logger.warn("cooldown {} onCooling 抛异常", spec.name, it) }
            }
            return CooldownAcquireResult.Cooling(remain, handled)
        }
    }

    override fun resetAll() {
        cache.invalidateAll()
        keyMutexes.invalidateAll()
    }

    /**
     * 清空单个桶。先看缓存里是否存在该 key（不存在直接 false，避免误报成功），
     * 再 invalidate；persistent 规则同步删 KV 快照，避免重启被回填复活。
     */
    override fun resetKey(keyEncoded: String): Boolean {
        val existed = cache.asMap().containsKey(keyEncoded)
        cache.invalidate(keyEncoded)
        keyMutexes.invalidate(keyEncoded)
        if (spec.persistent && store != null) {
            store.scheduleDelete(PersistentBucketStore.keyFor(spec.name, keyEncoded))
        }
        return existed
    }

    /**
     * 列出所有剩余时间 > 0 的 active 桶快照。
     *
     * 直接读 Caffeine 的 `asMap()`：复杂度 O(n)，桶数被 `maximumSize=10_000` 兜底，
     * 不会成瓶颈。Caffeine 的过期清理是惰性的，遍历时仍可能拿到刚好过期的桶，靠
     * `remainMs > 0` 过滤掉即可。
     */
    override fun activeEntries(now: Long): List<CooldownEntry> {
        return cache.asMap().entries.mapNotNull { (key, bucket) ->
            val remain = bucket.remainMs(now)
            if (remain <= 0) null else CooldownEntry(keyEncoded = key, remainMillis = remain)
        }
    }

    /** 手动注入桶；仅给 [CooldownInstaller] 启动回填用。 */
    internal fun primeBucket(keyStr: String, bucket: CooldownBucket) {
        cache.put(keyStr, bucket)
    }

    private fun persistIfNeeded(keyStr: String, bucket: CooldownBucket) {
        val store = store ?: return
        if (!spec.persistent) return
        val snapshot = (bucket as? SnapshotableBucket)?.snapshot() ?: return
        // 仅当桶剩余时间 > 5s 时写盘，避免高频小冷却把 KV 写穿
        val now = System.currentTimeMillis()
        if (bucket.remainMs(now) <= PERSIST_THRESHOLD_MS) return
        val kvKey = PersistentBucketStore.keyFor(spec.name, keyStr)
        store.scheduleWrite(kvKey, snapshot)
    }

    private companion object {
        /** 持久化写入阈值: 剩余时间小于等于该值时跳过写盘。 */
        private const val PERSIST_THRESHOLD_MS: Long = 5_000L
    }
}
