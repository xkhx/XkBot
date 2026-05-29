package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * 单个 active 冷却桶的 DTO，对应 [top.zoyn.xkbot.api.command.cooldown.CooldownEntry]。
 */
@Serializable
public data class CooldownEntryDto(
    val keyEncoded: String,
    val remainMillis: Long,
)

/**
 * 单条冷却规则的 DTO，对应 [top.zoyn.xkbot.api.command.cooldown.CooldownInspection]。
 */
@Serializable
public data class CooldownRuleDto(
    val name: String,
    val activeEntries: List<CooldownEntryDto>,
)

/** 冷却重置结果，沿用 ok/message 模式。 */
@Serializable
public data class CooldownActionResult(
    val ok: Boolean,
    val message: String = "",
)

/**
 * 冷却状态服务：查看 + 重置。
 *
 * 数据源 / 操作均通过 lambda 注入；[provider] 走
 * [top.zoyn.xkbot.api.command.cooldown.CooldownEngine.inspect]，三个 reset action 走
 * 对应的 `resetEntry` / `resetByName` / `resetAll`。
 *
 * 重置 action 为 null 时（理论上不会，装配方总会注入）返回 ok=false 兜底。
 */
public class CooldownService(
    private val provider: () -> List<CooldownRuleDto>,
    private val resetEntryAction: ((rule: String, keyEncoded: String) -> CooldownActionResult)? = null,
    private val resetRuleAction: ((rule: String) -> CooldownActionResult)? = null,
    private val resetAllAction: (() -> CooldownActionResult)? = null,
) {
    public fun snapshot(): List<CooldownRuleDto> = provider()

    /** 清单个桶（规则 + keyEncoded）。 */
    public fun resetEntry(rule: String, keyEncoded: String): CooldownActionResult =
        resetEntryAction?.invoke(rule, keyEncoded)
            ?: CooldownActionResult(false, "冷却重置不可用")

    /** 清整条规则的所有桶。 */
    public fun resetRule(rule: String): CooldownActionResult =
        resetRuleAction?.invoke(rule)
            ?: CooldownActionResult(false, "冷却重置不可用")

    /** 清空全部内联冷却。 */
    public fun resetAll(): CooldownActionResult =
        resetAllAction?.invoke()
            ?: CooldownActionResult(false, "冷却重置不可用")
}
