package top.zoyn.xkbot.api.command.cooldown

import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import java.util.concurrent.ConcurrentHashMap

/**
 * 父子链冷却执行模型 predict-then-commit 的核心。
 *
 * 调用流程: 
 * 1. dispatcher 从根到叶收集所有节点上的 [CooldownRuleSpec] 与具名 [Cooldown]；
 * 2. 调 [CooldownEngine.predict] 看是否有桶拒绝；返回值的 [PredictResult.Cooling] 包含
 *    剩余时间最长的那条规则与时长，dispatcher 据此触发**唯一一条**回执；
 * 3. 全部通过则调 [CooldownEngine.commit] 统一扣减额度。
 *
 * 实现要点: 
 * - **私聊 [CooldownScope.GROUP] 自动跳过**: [CommandSource] 非群消息时 group 桶不参与判定。
 * - **管理员豁免**: 每条规则在 predict / commit 之前检查 `cooldown.bypass.<name>`（具名）或
 *   `cooldown.bypass.*`（匿名规则；name 以 `anon-` 开头视为匿名）；命中豁免**直接跳过该桶**，
 *   既不参与 predict 也不参与 commit。
 * - **具名共享**: [CooldownRuleSpec.name] 相同则在内部共享同一 [Cooldown] 实例。
 * - **跨桶**不强一致: predict 与 commit 之间存在微小竞态，单桶内由 [Cooldown] 实现保证 thread-safety。
 *
 * 该对象是单例: 跨命令注册周期共享 spec 缓存。具名 [Cooldown] 在节点注销时仍保留，下次同名
 * 规则复用即可；如需主动清空走 [resetAll]。
 */
public object CooldownEngine {

    private val specCooldowns = ConcurrentHashMap<String, Cooldown>()

    /** 规则名 → 构造桶时实际生效的 spec（已合并配置覆盖），给 [ruleSpec] 只读展示用。 */
    private val effectiveSpecs = ConcurrentHashMap<String, CooldownRuleSpec>()

    /**
     * 由配置层注入的命名规则覆盖表（[CooldownRuleSpec.name] → [CooldownOverride]）。
     *
     * `cooldownFor(rule)` 在构造桶之前会先用这张表合并 spec: non-null 字段覆盖，
     * 其它保留代码里声明的值。覆盖只在桶**首次构造**时生效；改了配置后想立刻生效要
     * 先调 [resetAll] 或 [resetByName] 把已缓存的桶清掉。匿名规则（name 以 `anon-`
     * 开头）通常会随节点路径变化，建议显式给规则起名再走配置覆盖。
     */
    @Volatile
    private var overrides: Map<String, CooldownOverride> = emptyMap()

    /**
     * 全局豁免开关。默认 true: 每个桶在 predict / commit 前会先查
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
     * 与 predict 之间存在微小竞态: 跨桶不强一致，由 [Cooldown] 实现保证单桶 thread-safety。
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

    /** 仅测试 / 调试用: 清空所有内联规则的桶状态。 */
    public fun resetAll() {
        specCooldowns.values.forEach { runCatching { it.resetAll() } }
        specCooldowns.clear()
        effectiveSpecs.clear()
    }

    /**
     * 已构造规则实际生效的 spec（作用域、策略、窗口、容量、是否持久化，已合并配置覆盖）。
     * 规则未构造过返回 null。只读展示用。
     */
    public fun ruleSpec(name: String): CooldownRuleSpec? = effectiveSpecs[name]

    /**
     * 列出当前所有"已被构造过"的内联规则及其活跃桶快照。
     *
     * 给 Web 控制台 / 诊断脚本只读展示用。注意：
     * - 只覆盖**节点级 / 内联**规则（[cooldownFor] 缓存的桶）；外部 [cooldown] DSL
     *   构造的具名共享 [Cooldown] 实例**不**进 [specCooldowns]，本方法看不到它们。
     *   要全量观测需要再走具名注册中心，本阶段不做
     * - `activeEntries` 为空的规则会被过滤，避免列出 1000 条只剩名字的规则
     * - 排序按规则名字典序，便于前端稳定渲染
     */
    public fun inspect(now: Long = System.currentTimeMillis()): List<CooldownInspection> {
        return specCooldowns.entries
            .map { (name, cd) -> CooldownInspection(name, cd.activeEntries(now)) }
            .filter { it.activeEntries.isNotEmpty() }
            .sortedBy { it.name }
    }

    /**
     * 清空指定规则名的桶缓存。配置层调 [applyOverrides] 后，对受影响的规则名调本方法
     * 让下一次访问按新合并的 spec 重新构造桶。
     *
     * @return true 表示确实存在并清掉了该规则的桶；false 表示该规则名当前没有被构造过
     */
    public fun resetByName(name: String): Boolean {
        effectiveSpecs.remove(name)
        return specCooldowns.remove(name)?.also { runCatching { it.resetAll() } } != null
    }

    /**
     * 清空指定规则下的单个桶（按 [Cooldown.activeEntries] 暴露的 `keyEncoded` 定位）。
     *
     * 与 [resetByName] 的区别：本方法只清规则内的一个 key（如"用户 123 的冷却"），
     * 规则桶本身保留，其它 key 不受影响。
     *
     * @return true 表示确实清掉了一个存在的桶；false 表示规则名不存在 / key 不存在 / 实现不支持
     */
    public fun resetEntry(name: String, keyEncoded: String): Boolean {
        val cooldown = specCooldowns[name] ?: return false
        return cooldown.resetKey(keyEncoded)
    }

    /**
     * 由配置层注入命名规则覆盖表。内部做了浅拷贝，调用方不必关心后续修改。
     *
     * 当前实现**不会**主动 reset 已缓存的桶；如要让覆盖立刻对所有 hot 桶生效，
     * 调用方应在 [applyOverrides] 之后再调 [resetAll]。这是因为生产环境通常在
     * 启动期一次性推入 overrides，hot 桶在更新覆盖前还没构造，无须 reset；
     * 热重载场景再走 [resetAll] / [resetByName]。
     */
    public fun applyOverrides(overrides: Map<String, CooldownOverride>) {
        this.overrides = overrides.toMap()
    }

    /** 仅测试用: 读当前覆盖表。 */
    internal fun overridesSnapshot(): Map<String, CooldownOverride> = overrides

    /** 私聊场景下 group 桶自动跳过；其它情况由实现层自决。 */
    private fun shouldSkip(rule: CooldownRuleSpec, source: CommandSource): Boolean {
        if (rule.scope != CooldownScope.GROUP) return false
        return resolveGroupId(source) == null
    }

    /**
     * 管理员豁免查询: 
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
     *
     * 在构造桶之前会先用 [overrides] 合并 spec: 配置层传入的 [CooldownOverride] 会覆盖代码声明
     * 的 window / capacity / persistent / strategy 字段。
     */
    private fun cooldownFor(rule: CooldownRuleSpec): Cooldown {
        return specCooldowns.computeIfAbsent(rule.name) {
            val effectiveSpec = overrides[rule.name]?.let(rule::applyOverride) ?: rule
            effectiveSpecs[rule.name] = effectiveSpec
            cooldown(effectiveSpec.name) {
                window = effectiveSpec.window
                capacity = effectiveSpec.capacity
                strategy = effectiveSpec.strategy
                persistent = effectiveSpec.persistent
                key { src -> deriveKey(effectiveSpec, src) }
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

/** 命中桶来源描述: 内联规则或具名共享 [Cooldown]。 */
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

/**
 * [CooldownEngine.inspect] 的单条结果：一条规则名 + 该规则当前所有 active 桶快照。
 *
 * 只读对外暴露，无法用来触发任何状态变更。
 */
public data class CooldownInspection(
    public val name: String,
    public val activeEntries: List<CooldownEntry>,
)
