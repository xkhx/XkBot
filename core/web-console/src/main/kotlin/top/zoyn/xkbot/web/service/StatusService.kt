package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * Bot 状态快照 DTO。
 */
@Serializable
public data class StatusDto(
    val running: Boolean,
    val uptimeMs: Long,
    val version: String,
    val bots: List<BotInfo>,
    val pluginsCount: Int,
)

@Serializable
public data class BotInfo(
    val id: Long,
    val platform: String,
)

/**
 * 状态聚合服务：把框架运行时数据汇总为 [StatusDto]。
 *
 * 由 WebConsoleServer 注入数据源 lambda，避免直接耦合 RuntimeContext / PluginManager。
 */
public class StatusService(
    private val versionProvider: () -> String,
    private val startTimeProvider: () -> Long,
    private val botsProvider: () -> List<BotInfo>,
    private val pluginsCountProvider: () -> Int,
) {

    public fun snapshot(): StatusDto = StatusDto(
        running = true,
        uptimeMs = System.currentTimeMillis() - startTimeProvider(),
        version = versionProvider(),
        bots = botsProvider(),
        pluginsCount = pluginsCountProvider(),
    )
}
