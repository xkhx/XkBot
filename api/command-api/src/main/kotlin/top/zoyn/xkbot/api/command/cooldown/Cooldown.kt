package top.zoyn.xkbot.api.command.cooldown

import top.zoyn.xkbot.api.command.CommandSource
import kotlin.time.Duration

/**
 * 冷却策略。
 *
 * - [FIXED_WINDOW]: 固定窗口，窗口结束时整体重置；唯一支持持久化的策略。
 * - [TOKEN_BUCKET]: 经典令牌桶，按 `capacity / window` 速率连续补充。
 * - [SLIDING_WINDOW]: 滑动窗口，仅记录最近一段时间内的 acquire 时间戳。
 */
public enum class CooldownStrategy { FIXED_WINDOW, TOKEN_BUCKET, SLIDING_WINDOW }

/**
 * 冷却 acquire 结果。
 *
 * - [Acquired]: 成功获取一个名额，应继续执行。
 * - [Cooling]: 被冷却拦下；`handled = true` 表示实现已经调用过用户提供的
 *   `onCooling`，DSL 不再重复输出默认 reply。
 */
public sealed interface CooldownAcquireResult {
    public data object Acquired : CooldownAcquireResult
    public data class Cooling(
        public val remainMillis: Long,
        public val handled: Boolean,
    ) : CooldownAcquireResult
}

/**
 * 冷却 SPI。由 [cooldown] DSL 构造，供具名共享冷却使用；节点级 `cooldown {}` 内联规则
 * 走 [CooldownRuleSpec] 而非这里。
 *
 * 该接口对外是「单桶」抽象。框架的 predict-then-commit 通过 [peek] / [commit] 两步实现: 
 * - 先在所有桶上调 [peek] 看是否有额度（不消费）；
 * - 全部通过后再统一调 [commit] 真正扣减额度。
 *
 * 旧 [tryAcquire] 在向后兼容场景下保留: 等价于 peek + commit + onCooling 兜底，仍是
 * 单桶语义。新代码请优先用 [peek] / [commit]。
 */
public interface Cooldown {
    public val name: String

    /**
     * 只读地判断当前 source 是否能获取额度，**不消费**。
     *
     * 返回 0 表示当前可获取；正值是剩余等待毫秒数。
     */
    public suspend fun peek(source: CommandSource): Long

    /**
     * 真正扣减一个额度。调用方需先 [peek] 确认 0；不做检查直接 commit 在并发下可能超卖一格，
     * 实现层应保证单桶 thread-safety。
     */
    public suspend fun commit(source: CommandSource)

    /**
     * 一步式: peek 不通过则触发 onCooling 并返回 [CooldownAcquireResult.Cooling]；
     * 通过则 commit + 返回 [CooldownAcquireResult.Acquired]。
     *
     * 默认实现走 peek + commit。实现可视情况 override 优化。
     */
    public suspend fun tryAcquire(source: CommandSource): CooldownAcquireResult {
        val remain = peek(source)
        if (remain == 0L) {
            commit(source)
            return CooldownAcquireResult.Acquired
        }
        return CooldownAcquireResult.Cooling(remain, handled = false)
    }

    /** 仅测试 / 调试用: 清空所有桶。 */
    public fun resetAll()

    /**
     * 清空单个桶（按 [activeEntries] 返回的 `keyEncoded` 定位）。
     *
     * 给 Web 控制台 / 诊断脚本"精确解除某用户 / 某群的冷却"用。
     *
     * 默认实现返回 false（不支持），让 [FallbackInMemoryCooldown] / 测试 stub / 第三方
     * 实现都不必强制 override。完整实现见 `core/cooldown-impl/CaffeineCooldown`。
     *
     * @param keyEncoded 由 [activeEntries] 暴露的稳定 key 字符串（如 `u:123` / `g:456`）
     * @return true 表示确实清掉了一个存在的桶；false 表示桶不存在或实现不支持
     */
    public fun resetKey(keyEncoded: String): Boolean = false

    /**
     * 列出当前所有 active 桶（剩余时间 > 0）的只读快照，给 Web 控制台 / 诊断脚本展示用。
     *
     * 默认实现返回空列表，让 [FallbackInMemoryCooldown] / 测试 stub / 第三方实现都不必
     * 强制 override。完整实现见 `core/cooldown-impl/CaffeineCooldown`。
     *
     * @param now 时间基准；通常调用方传 [System.currentTimeMillis] 即可
     */
    public fun activeEntries(now: Long = System.currentTimeMillis()): List<CooldownEntry> = emptyList()
}

/**
 * 单个 active 冷却桶的只读快照。
 *
 * @property keyEncoded `CooldownKeyEncoder.encode` 输出的稳定字符串，例如 `u:123` /
 *  `g:456` / `b:789` / `*` / `s:custom`。前端用作展示与分组依据，**不**是稳定的对外协议
 * @property remainMillis 剩余等待毫秒数，> 0
 */
public data class CooldownEntry(
    public val keyEncoded: String,
    public val remainMillis: Long,
)

/** 构造一个 [Cooldown]。底层实现由 [CooldownFactory] 决定。 */
public fun cooldown(name: String, block: CooldownBuilder.() -> Unit): Cooldown {
    val builder = CooldownBuilder(name).apply(block)
    return CooldownFactory.build(builder.snapshot())
}

@DslMarker
public annotation class CooldownDsl

@CooldownDsl
public class CooldownBuilder internal constructor(public val name: String) {
    public var window: Duration = Duration.ZERO
    public var capacity: Int = 1
    public var strategy: CooldownStrategy = CooldownStrategy.FIXED_WINDOW

    /**
     * 是否把桶状态写入 [top.zoyn.xkbot.api.storage.KeyValueStore]，跨重启续命。
     *
     * 当前仅 [CooldownStrategy.FIXED_WINDOW] 支持；其它策略 + persistent=true 在构造时抛 [IllegalArgumentException]。
     */
    public var persistent: Boolean = false

    private var keyExtractor: (CommandSource) -> CooldownKey = { CooldownKey.subject(it.subject) }
    private var coolingHandler: (suspend (CommandSource, Long) -> Unit)? = null

    /** 自定义 key 维度。默认按 [CooldownKey.subject] 散开。 */
    public fun key(extractor: (CommandSource) -> CooldownKey) {
        keyExtractor = extractor
    }

    /**
     * 命中冷却时的回调。设置后实现会调用它，并在 [CooldownAcquireResult.Cooling.handled]
     * 字段标 true，让命令 DSL 不再重复输出默认提示。
     */
    public fun onCooling(handler: suspend (CommandSource, Long) -> Unit) {
        coolingHandler = handler
    }

    internal fun snapshot(): CooldownSpec = CooldownSpec(
        name = name,
        window = window,
        capacity = capacity,
        strategy = strategy,
        persistent = persistent,
        keyExtractor = keyExtractor,
        coolingHandler = coolingHandler,
    )
}

/** [CooldownBuilder] 的不可变快照，作为实现层创建 [Cooldown] 的输入。 */
public data class CooldownSpec(
    public val name: String,
    public val window: Duration,
    public val capacity: Int,
    public val strategy: CooldownStrategy,
    public val persistent: Boolean,
    public val keyExtractor: (CommandSource) -> CooldownKey,
    public val coolingHandler: (suspend (CommandSource, Long) -> Unit)?,
)

/**
 * 全局冷却工厂。框架启动时（`CooldownInstaller.attach`）会替换 [delegate] 为带 KV 持久化
 * 能力的 Caffeine 实现；测试或独立运行时保留默认的内存实现，便于插件单测。
 */
public object CooldownFactory {
    @Volatile
    private var delegate: (CooldownSpec) -> Cooldown = ::fallbackMemoryFactory

    /** 安装新的工厂。多次调用以最后一次为准。 */
    public fun install(factory: (CooldownSpec) -> Cooldown) {
        delegate = factory
    }

    public fun build(spec: CooldownSpec): Cooldown = delegate(spec)

    /** 还原为默认内存工厂；主要给测试用。 */
    public fun resetToDefault() {
        delegate = ::fallbackMemoryFactory
    }

    private fun fallbackMemoryFactory(spec: CooldownSpec): Cooldown = FallbackInMemoryCooldown(spec)
}
