package top.zoyn.xkbot.cooldown

import kotlinx.coroutines.CoroutineScope
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.cooldown.Cooldown
import top.zoyn.xkbot.api.command.cooldown.CooldownFactory
import top.zoyn.xkbot.api.command.cooldown.CooldownSpec
import top.zoyn.xkbot.api.command.cooldown.CooldownStrategy
import top.zoyn.xkbot.api.storage.StorageService
import top.zoyn.xkbot.cooldown.strategies.FixedWindowBucket
import java.util.concurrent.ConcurrentHashMap

/**
 * 把 Caffeine + KV 持久化的 [Cooldown] 实现装到 [CooldownFactory]。
 *
 * 使用顺序: 
 * 1. 框架启动时调 [attach]，拿到 [StorageService] 与全局 scope。
 * 2. 插件 / 命令通过 [top.zoyn.xkbot.api.command.cooldown.cooldown] DSL 创建 Cooldown，
 *    实际由这里的 factory 走 [CaffeineCooldown]。
 * 3. 框架关停时调 [shutdown]，等所有未完成的 KV 写入完成；超时强行返回。
 *
 * 单例: 单进程不会有两个 Runtime 同时 attach；多次 attach 以最后一次为准。
 */
public object CooldownInstaller {

    private val logger = LoggerFactory.getLogger(CooldownInstaller::class.java)

    @Volatile private var store: PersistentBucketStore? = null

    /** 已注册的 cooldown 实例（用于回填后查找对应实现）。 */
    private val registry = ConcurrentHashMap<String, CaffeineCooldown>()

    public fun attach(storage: StorageService, scope: CoroutineScope) {
        val store = PersistentBucketStore(storage.kv(), scope).also { this.store = it }
        CooldownFactory.install { spec -> buildCooldown(spec, store) }
        logger.info("CooldownInstaller 已 attach 到 StorageService")
    }

    /** 等所有在途 KV 写入完成；之后还原为默认内存工厂。 */
    public fun shutdown(timeoutMillis: Long = 5_000L) {
        store?.let {
            it.joinPending(timeoutMillis)
            it.close()
        }
        store = null
        registry.clear()
        CooldownFactory.resetToDefault()
        logger.info("CooldownInstaller 已关停")
    }

    private fun buildCooldown(spec: CooldownSpec, store: PersistentBucketStore): Cooldown {
        // attach 完成后才做严格校验；fallback 工厂的校验已在 FallbackInMemoryCooldown 里。
        require(spec.capacity >= 1) { "capacity 必须 >= 1，当前 ${spec.capacity}" }
        require(spec.window.inWholeMilliseconds > 0) { "window 必须 > 0，当前 ${spec.window}" }

        val effectiveStore = if (spec.persistent) store else null
        val cooldown = CaffeineCooldown(spec, effectiveStore)

        if (spec.persistent && spec.strategy == CooldownStrategy.FIXED_WINDOW) {
            // 同名重新创建会覆盖；最后一个为准
            registry[spec.name] = cooldown
            store.restoreAll(spec.name) { kvKey, snapshot ->
                val encoded = PersistentBucketStore.extractEncodedKey(spec.name, kvKey) ?: return@restoreAll
                val bucket = FixedWindowBucket(
                    capacity = spec.capacity,
                    windowMs = spec.window.inWholeMilliseconds,
                    initialStart = snapshot.windowStartMs,
                ).also { it.restore(snapshot) }
                cooldown.primeBucket(encoded, bucket)
            }
            logger.info("已回填 cooldown {} 的持久化快照", spec.name)
        }
        return cooldown
    }
}
