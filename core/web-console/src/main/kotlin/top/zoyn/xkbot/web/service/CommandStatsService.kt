package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * 单条命令统计。
 */
@Serializable
public data class CommandStatItem(
    val command: String,
    val count: Long,
    val lastExecutedAtMs: Long,
)

/**
 * 框架派发延迟统计。
 */
@Serializable
public data class LatencyStats(
    val avgMs: Double,
    val p95Ms: Double,
    val maxMs: Double,
    val sampleCount: Int,
)

/**
 * 命令统计 + 框架延迟聚合 DTO。
 */
@Serializable
public data class CommandStatsDto(
    val totalCount: Long,
    val items: List<CommandStatItem>,
    val latency: LatencyStats? = null,
)

/**
 * 命令统计服务：从框架的 CommandStats 单例读取数据，转为 DTO。
 *
 * 由 WebConsoleServer 注入数据源 lambda，避免直接依赖 command-brigadier 模块。
 */
public class CommandStatsService(
    private val provider: () -> CommandStatsDto,
) {
    public fun snapshot(): CommandStatsDto = provider()
}
