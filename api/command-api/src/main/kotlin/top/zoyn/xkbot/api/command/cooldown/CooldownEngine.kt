package top.zoyn.xkbot.api.command.cooldown

import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import java.util.concurrent.ConcurrentHashMap

/**
 * 父子链冷却执行模型 predict-then-commit 的核心。
 *
 * 调用流程：
 * 1. dispatcher 从根到叶收集所有节点上的 [CooldownRuleSpec] 与具名 [Cooldown]；
 * 2. 调 [CooldownEngine.predict] 看是否有桶拒绝；返回值的 [PredictResult.Cooling] 包含
 *    剩余时间最长的那条规则与时长，dispatcher 据此触发**唯一一条**回执；
 * 3. 全部通过则调 [CooldownEngine.commit] 统一扣减额度。
 *
 * 实现要点：
 * - **私聊 [CooldownScope.GROUP] 自动跳过**：[CommandSource] 非群消息时 group 桶不参与判定。
 * - **管理员豁免**：每条规则在 predict / commit 之前检查 `cooldown.bypass.<name>`（具名）或
 *   `cooldown.bypass.*`（匿名规则；name 以 `anon-` 开头视为匿名）；命中豁免**直接跳过该桶**，
 *   既不参与 predict 也不参与 commit。
 * - **具名共享**：[CooldownRuleSpec.name] 相同则在内部共享同一 [Cooldown] 实例。
 * - **跨桶**不强一致：predict 与 commit 之间存在微小竞态，单桶内由 [Cooldown] 实现保证 thread-safety。
 *
 * 该对象是单例：跨命令注册周期共享 spec 缓存。具名 [Cooldown] 在节点注销时仍保留，下次同名
 * 规则复用即可；如需主动清空走 [resetAll]。
 */
public object CooldownEngine {

    private val specCooldowns = ConcurrentHashMap<String, Cooldown>()

    /**
     * 全局豁免开关。默认 true：每个桶在 predict / commit 前会先查
     * `cooldown.bypass.<name>` / `cooldown.bypass.*`。
     *
     * 单元测试若需要绕开 [top.zoyn.xkbot.api.command.ConsoleCommandSource.hasPermission]
     * 默认永真带来的"控制台所有冷却豁免"行为，可在测试 setUp 中临时设为 false。
     */
    @Volatile
    public var bypassEnabled: Boolean = true

    /**
     * 把 [rules] 与 [sharedCooldowns] 拍平成一个统一执行清单，依次 [Cooldown.peek]。
     *
     * 任一桶剩余时间 > 0 即视为拒绝；返回剩余时间**最长**的那条作为代表。
     */
    public suspend fun predict(
        rules: List<CooldownRuleSpec>,
        sharedCooldowns: List<Cooldown>,
        source: CommandSource,
    ): PredictResult {
        var worstRemain = 0L
        var worstRule: RuleHandle? = null
        for (rule in rules) {
            if (shouldSkip(rule, source)) continue
            if (isBypassed(rule.name, source)) continue
            val cooldown = cooldownFor(rule)
            val remain = cooldown.peek(source)
            if (remain > worstRemain) {
                worstRemain = remain
                worstRule = RuleHandle.Inline(rule)
            }
        }
        for (named in sharedCooldowns) {
            if (isBypassed(named.name, source)) continue
            val remain = named.peek(source)
            if (remain > worstRemain) {
                worstRemain = remain
                worstRule = RuleHandle.Named(named)
            }
        }
        return if (worstRule == null) PredictResult.Pass else PredictResult.Cooling(worstRule, worstRemain)
    }

    /**
     * predict 全部通过后调用，统一扣减额度。
     *
     * 与 predict 之间存在微小竞态：跨桶不强一致，由 [Cooldown] 实现保证单桶 thread-safety。
     */
    public suspend fun commit(
        rules: List<CooldownRuleSpec>,
        sharedCooldowns: List<Cooldown>,
        source: CommandSource,
    ) {
        for (rule in rules) {
            if (shouldSkip(rule, source)) continue
            if (isBypassed(rule.name, source)) continue
            val cooldown = cooldownFor(rule)
            cooldown.commit(source)
        }
        for (named in sharedCooldowns) {
            if (isBypassed(named.name, source)) continue
            named.commit(source)
        }
    }

    /** 仅测试 / 调试用：清空所有内联规则的桶状态。 */
    public fun resetAll() {
        specCooldowns.values.forEach { runCatching { it.resetAll() } }
        specCooldowns.clear()
    }

    /** 私聊场景下 group 桶自动跳过；其它情况由实现层自决。 */
    private fun shouldSkip(rule: CooldownRuleSpec, source: CommandSource): Boolean {
        if (rule.scope != CooldownScope.GROUP) return false
        return resolveGroupId(source) == null
    }

    /**
     * 管理员豁免查询：
     * - 具名规则查 `cooldown.bypass.<name>`
     * - 匿名规则（name 以 `anon-` 开头）查 `cooldown.bypass.*`
     *
     * 命中豁免时桶完全不参与判定 / 消费。
     */
    private suspend fun isBypassed(name: String, source: CommandSource): Boolean {
        if (!bypassEnabled) return false
        val node = if (name.startsWith("anon-")) "cooldown.bypass.*" else "cooldown.bypass.$name"
        return runCatching { source.hasPermission(node) }.getOrDefault(false)
    }

    private fun resolveGroupId(source: CommandSource): Long? {
        return (source.subject as? GroupMemberSubject)?.groupId
    }

    /**
     * 把 spec 转成单桶 [Cooldown]。具名规则在 [specCooldowns] 内复用——多个命令节点共享同名规则
     * 时落到同一个桶，符合"具名共享冷却"语义。
     */
    private fun cooldownFor(rule: CooldownRuleSpec): Cooldown {
        return specCooldowns.computeIfAbsent(rule.name) {
            cooldown(rule.name) {
                window = rule.window
                capacity = rule.capacity
                strategy = rule.strategy
                persistent = rule.persistent
                key { src -> deriveKey(rule, src) }
            }
        }
    }

    private fun deriveKey(rule: CooldownRuleSpec, source: CommandSource): CooldownKey {
        return when (rule.scope) {
            CooldownScope.USER -> CooldownKey.user(source.subject.userId)
            CooldownScope.GROUP -> {
                // 私聊场景在 [shouldSkip] 已被过滤；这里 groupId 必非 null
                CooldownKey.group(resolveGroupId(source)!!)
            }
            CooldownScope.GLOBAL -> CooldownKey.global()
            CooldownScope.BOT -> CooldownKey.bot(resolveBotId(source))
            CooldownScope.CUSTOM -> {
                val builder = rule.keyBuilder
                    ?: error("CooldownRuleSpec ${rule.name} 声明 CUSTOM 作用域但未提供 keyBuilder")
                builder.invoke(source)
                    ?: CooldownKey.string("__skip__:${rule.name}") // 自定义 key 返回 null 等价于跳过该桶（用唯一 key 做 no-op）
            }
        }
    }

    /** Bot id 从命令源派生；控制台 / 无 bot 场景退化为 0L 单桶。 */
    private fun resolveBotId(source: CommandSource): Long {
        val bot = (source as? top.zoyn.xkbot.api.command.MessageCommandSource)?.bot
        return bot?.id ?: 0L
    }
}

/** 命中桶来源描述：内联规则或具名共享 [Cooldown]。 */
public sealed interface RuleHandle {
    public data class Inline(public val rule: CooldownRuleSpec) : RuleHandle
    public data class Named(public val cooldown: Cooldown) : RuleHandle
}

/** [CooldownEngine.predict] 的结果。 */
public sealed interface PredictResult {
    /** 全部通过；调用方应继续 [CooldownEngine.commit] 然后 execute。 */
    public data object Pass : PredictResult

    /** 至少一桶拒绝；[handle] 是剩余时间最长的桶，[remainMillis] 是它的剩余毫秒数。 */
    public data class Cooling(public val handle: RuleHandle, public val remainMillis: Long) : PredictResult
}
