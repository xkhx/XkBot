package top.zoyn.xkbot.api.command.cooldown

import top.zoyn.xkbot.api.command.CommandSource
import kotlin.time.Duration

/**
 * 冷却作用域。
 *
 * 决定默认 key 的散开维度。具体语义: 
 *
 * | 作用域 | 默认 key | 用途 |
 * |---|---|---|
 * | [USER]   | `(name, botId, userId)` | 防个人疲劳触发 |
 * | [GROUP]  | `(name, botId, groupId)` | 防群内刷屏；私聊场景该桶自动跳过 |
 * | [GLOBAL] | `(name)` | 跨 bot 跨群的总闸门 |
 * | [BOT]    | `(name, botId)` | 多 Bot 账号场景下单账号节流 |
 * | [CUSTOM] | 用户自定义 keyBuilder | 兜底 |
 */
public enum class CooldownScope { USER, GROUP, GLOBAL, BOT, CUSTOM }

/**
 * 节点级 / 内联冷却的不可变规则描述。
 *
 * 一条命令节点上可挂多条 [CooldownRuleSpec]（多桶串行判定）；同时可以挂任意数量的
 * 具名共享冷却（[Cooldown]），二者并存。
 *
 * key 构造: 
 * - 内置 [USER] / [GROUP] / [GLOBAL] / [BOT] 作用域 → 由框架按 [name] + 命令源派生默认 key。
 * - [CUSTOM] 作用域 → 走 [keyBuilder]，由插件作者自定义维度。
 *
 * 私聊场景下 [GROUP] 桶 **自动跳过**（[GroupKey] 缺失），其余桶照常判定。
 */
public data class CooldownRuleSpec(
    /** 规则名；用于配置覆盖、埋点标签、bypass 权限节点等。 */
    public val name: String,
    public val scope: CooldownScope,
    public val window: Duration,
    public val capacity: Int = 1,
    public val strategy: CooldownStrategy = CooldownStrategy.FIXED_WINDOW,
    public val persistent: Boolean = false,
    /** 仅在 [CooldownScope.CUSTOM] 时生效。返回 null 表示该桶跳过。 */
    public val keyBuilder: ((CommandSource) -> CooldownKey?)? = null,
)
