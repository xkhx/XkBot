package top.zoyn.xkbot.config

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.cooldown.CooldownOverride
import top.zoyn.xkbot.api.command.cooldown.CooldownStrategy
import kotlin.time.Duration

/**
 * 把 HOCON 友好版的 [CooldownOverrideEntry] 转成运行期 [CooldownOverride]。
 *
 * - 空串 / 0 / null 视为「不覆盖」，对应字段返回 null
 * - 时长字面量按 [Duration.parse] 解析，失败时打 warn 并跳过该字段
 * - 策略名大小写不敏感，未知值打 warn 并跳过
 */
public object CooldownOverrideMapper {

    private val logger = LoggerFactory.getLogger(CooldownOverrideMapper::class.java)

    public fun toRuntime(name: String, entry: CooldownOverrideEntry): CooldownOverride {
        val window = parseDurationOrNull(name, entry.window)
        val capacity = entry.capacity.takeIf { it > 0 }
        val strategy = parseStrategyOrNull(name, entry.strategy)
        return CooldownOverride(
            window = window,
            capacity = capacity,
            persistent = entry.persistent,
            strategy = strategy,
        )
    }

    /**
     * 把整张 [CooldownOverrideEntry] 表批量转成 [CooldownOverride] 表。
     *
     * 完全空的覆盖（所有字段都 null）会被丢弃，避免污染运行期 overrides 缓存。
     */
    public fun toRuntimeAll(map: Map<String, CooldownOverrideEntry>): Map<String, CooldownOverride> =
        map.mapValues { (name, entry) -> toRuntime(name, entry) }
            .filterValues { it.window != null || it.capacity != null || it.persistent != null || it.strategy != null }

    private fun parseDurationOrNull(name: String, raw: String): Duration? {
        if (raw.isBlank()) return null
        return runCatching { Duration.parse(raw) }
            .onFailure { logger.warn("xkbot.cooldowns.{}.window 解析失败 raw={} 原因={}", name, raw, it.message) }
            .getOrNull()
    }

    private fun parseStrategyOrNull(name: String, raw: String): CooldownStrategy? {
        if (raw.isBlank()) return null
        val normalized = raw.trim().uppercase().replace('-', '_')
        return runCatching { CooldownStrategy.valueOf(normalized) }
            .onFailure {
                logger.warn(
                    "xkbot.cooldowns.{}.strategy 未识别 raw={}（合法值: {}）",
                    name, raw, CooldownStrategy.values().joinToString { it.name },
                )
            }
            .getOrNull()
    }
}
