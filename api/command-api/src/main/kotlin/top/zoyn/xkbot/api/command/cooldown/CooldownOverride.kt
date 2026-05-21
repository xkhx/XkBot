package top.zoyn.xkbot.api.command.cooldown

import kotlin.time.Duration

/**
 * 由配置层提供给 [CooldownEngine] 的覆盖项。每个字段都是 nullable: 
 * 仅 non-null 字段会覆盖 [CooldownRuleSpec] 上对应的字段。
 *
 * 例如运维想把代码里声明的 `admin-ops` 规则窗口从 3s 调到 5s，可以传
 * `CooldownOverride(window = 5.seconds)` 进 [CooldownEngine.applyOverrides]，
 * 框架在下次构造该规则的桶时使用合并后的 spec。
 *
 * 注意: 覆盖**不**改 [CooldownRuleSpec.scope] 与 [CooldownRuleSpec.name]，也不会替换
 * 自定义 [CooldownRuleSpec.keyBuilder]。这两项属于命令树拓扑层的语义，配置文件不参与。
 */
public data class CooldownOverride(
    public val window: Duration? = null,
    public val capacity: Int? = null,
    public val persistent: Boolean? = null,
    public val strategy: CooldownStrategy? = null,
)

/**
 * 把 [override] 合并到当前 [CooldownRuleSpec]: non-null 字段覆盖；其它保留原值。
 *
 * 返回新实例（[CooldownRuleSpec] 是 data class，原对象不被修改）。
 */
public fun CooldownRuleSpec.applyOverride(override: CooldownOverride): CooldownRuleSpec = copy(
    window = override.window ?: window,
    capacity = override.capacity ?: capacity,
    persistent = override.persistent ?: persistent,
    strategy = override.strategy ?: strategy,
)
