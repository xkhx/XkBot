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

/**
 * 冷却状态查看服务。
 *
 * 由 [WebConsoleServer] 注入数据源 lambda；lambda 内部一般直接调
 * [top.zoyn.xkbot.api.command.cooldown.CooldownEngine.inspect]，把结果映射为 DTO。
 *
 * 只读：本服务不暴露 reset / drop 之类操作，避免误点。
 */
public class CooldownService(
    private val provider: () -> List<CooldownRuleDto>,
) {
    public fun snapshot(): List<CooldownRuleDto> = provider()
}
