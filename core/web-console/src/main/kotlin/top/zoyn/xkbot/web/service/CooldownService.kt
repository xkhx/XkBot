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
 *
 * 元信息字段来自规则实际生效的 spec（已合并配置覆盖）；拿不到时保持默认值，前端自行兜底。
 * - [scope]：`USER` / `GROUP` / `GLOBAL` / `BOT` / `CUSTOM`（枚举名），未知为空串
 * - [strategy]：`FIXED_WINDOW` / `TOKEN_BUCKET` / `SLIDING_WINDOW`（枚举名），未知为空串
 * - [windowMs]：窗口毫秒数，未知为 0；[window] 为展示用字符串（如 `30s`、`1m30s`）
 * - [capacity]：窗口内允许次数，未知为 0
 * - [plugin]：所属插件 id；当前引擎不记录归属，拿不到为 null
 */
@Serializable
public data class CooldownRuleDto(
    val name: String,
    val activeEntries: List<CooldownEntryDto>,
    val scope: String = "",
    val strategy: String = "",
    val windowMs: Long = 0,
    val window: String = "",
    val capacity: Int = 0,
    val persistent: Boolean = false,
    val plugin: String? = null,
)

/** 把窗口毫秒数格式化为展示用字符串：`1h30m`、`45s`、`500ms`；≤ 0 返回空串。 */
public fun formatCooldownWindow(ms: Long): String {
    if (ms <= 0) return ""
    if (ms % 1000 != 0L) return if (ms < 1000) "${ms}ms" else "${ms / 1000.0}s"
    var s = ms / 1000
    val parts = buildList {
        val d = s / 86_400; s %= 86_400
        val h = s / 3600; s %= 3600
        val m = s / 60; s %= 60
        if (d > 0) add("${d}d")
        if (h > 0) add("${h}h")
        if (m > 0) add("${m}m")
        if (s > 0) add("${s}s")
    }
    return parts.joinToString("")
}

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
