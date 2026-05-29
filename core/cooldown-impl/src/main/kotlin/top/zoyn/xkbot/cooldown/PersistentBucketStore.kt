package top.zoyn.xkbot.cooldown

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.storage.KeyValueStore
import top.zoyn.xkbot.cooldown.strategies.FixedWindowBucket
import top.zoyn.xkbot.cooldown.strategies.FixedWindowSnapshot
import java.util.concurrent.ConcurrentHashMap

/**
 * 写入 / 回填 [KeyValueStore] 的 [FixedWindowSnapshot] 持久化层。
 *
 * 设计:
 * - **write-through 异步**: [scheduleWrite] 立刻返回，真正的 KV.put 走 [scope] 异步执行。
 * - **同 key 串行**: 每个 KV key 一个 [Mutex]（挂在 Caffeine cache 里随活跃度过期，避免长跑
 *   下基数膨胀），不同 key 完全并行。
 * - **关停 join**: [joinPending] 在 BootstrapMain.shutdown 中调用，等所有在途写完成（带超时）。
 *
 * KV key 形如 `cooldown:<name>:<keyHash>`，便于按前缀 list。
 */
@OptIn(ExperimentalSerializationApi::class)
internal class PersistentBucketStore(
    private val kv: KeyValueStore,
    parentScope: CoroutineScope,
) {
    private val logger = LoggerFactory.getLogger(PersistentBucketStore::class.java)
    private val supervisor = SupervisorJob(parentScope.coroutineContext[Job])
    private val scope = CoroutineScope(parentScope.coroutineContext + supervisor + CoroutineName("cooldown-store"))
    private val cbor = Cbor { encodeDefaults = true }

    /**
     * 同 key 串行用的 [Mutex]，挂在 Caffeine cache 上随活跃度自动过期 + 容量兜底。
     * 用 `ConcurrentHashMap` 累积曾经导致长跑内存泄漏：高基数 key（如 `u:<userId>:<botId>`）
     * 会无限增长。Caffeine 的 expireAfterAccess + maximumSize 让 mutex 跟随访问活跃度回收。
     */
    private val mutexes: Cache<String, Mutex> = Caffeine.newBuilder()
        .expireAfterAccess(java.time.Duration.ofMinutes(10))
        .maximumSize(10_000)
        .build()
    private val pending = ConcurrentHashMap.newKeySet<Job>()

    fun scheduleWrite(kvKey: String, snapshot: FixedWindowSnapshot) {
        val job = scope.launch(Dispatchers.IO) {
            val mutex = mutexes.get(kvKey) { Mutex() }
            mutex.withLock {
                runCatching { kv.put(kvKey, cbor.encodeToByteArray(FixedWindowSnapshot.serializer(), snapshot)) }
                    .onFailure { logger.warn("写入冷却快照失败 key={} 原因={}", kvKey, it.message) }
            }
        }
        pending += job
        job.invokeOnCompletion { pending -= job }
    }

    /**
     * 异步删除单个持久化冷却快照。给"Web 控制台手动重置冷却"用——清掉内存桶后
     * 同步把 KV 里的快照也删掉，避免重启后被回填复活。
     *
     * 与 [scheduleWrite] 共用同 key 的 [Mutex] 串行，避免 delete 与在途 write 乱序。
     */
    fun scheduleDelete(kvKey: String) {
        val job = scope.launch(Dispatchers.IO) {
            val mutex = mutexes.get(kvKey) { Mutex() }
            mutex.withLock {
                runCatching { kv.remove(kvKey) }
                    .onFailure { logger.warn("删除冷却快照失败 key={} 原因={}", kvKey, it.message) }
            }
        }
        pending += job
        job.invokeOnCompletion { pending -= job }
    }

    /**
     * 按 `cooldown:<name>:` 前缀回填到 [restore]。
     *
     * 阻塞调用: 仅在 [CooldownInstaller.attach] 启动期使用，量不大。
     */
    fun restoreAll(name: String, restore: (String, FixedWindowSnapshot) -> Unit) {
        val prefix = prefixFor(name)
        runBlocking {
            val keys = kv.list(prefix)
            for (kvKey in keys) {
                val raw = kv.get(kvKey) ?: continue
                val snapshot: FixedWindowSnapshot = try {
                    cbor.decodeFromByteArray(FixedWindowSnapshot.serializer(), raw)
                } catch (t: Throwable) {
                    logger.warn("反序列化冷却快照失败 key={} 原因={}", kvKey, t.message)
                    continue
                }
                if (snapshot.version != FixedWindowSnapshot.CURRENT_VERSION) {
                    logger.warn(
                        "丢弃版本不兼容的冷却快照 key={} version={} 当前期望={}",
                        kvKey, snapshot.version, FixedWindowSnapshot.CURRENT_VERSION,
                    )
                    continue
                }
                restore(kvKey, snapshot)
            }
        }
    }

    /** 等所有在途写完成；超时不再等。 */
    fun joinPending(timeoutMillis: Long = 5_000L) {
        val snapshot = pending.toList()
        if (snapshot.isEmpty()) return
        runBlocking {
            withTimeoutOrNull(timeoutMillis) { snapshot.joinAll() }
                ?: logger.warn("等待冷却持久化写入超时（>{}ms），跳过 {} 个未完成任务", timeoutMillis, snapshot.size)
        }
    }

    fun close() {
        supervisor.cancel()
    }

    companion object {
        fun prefixFor(name: String): String = "cooldown:$name:"
        fun keyFor(name: String, encodedKey: String): String = prefixFor(name) + encodedKey

        /** 反推: 从 KV key 提取出 [CooldownKeyEncoder] 编码后的 key 字符串。 */
        fun extractEncodedKey(name: String, kvKey: String): String? {
            val prefix = prefixFor(name)
            return if (kvKey.startsWith(prefix)) kvKey.substring(prefix.length) else null
        }
    }
}
