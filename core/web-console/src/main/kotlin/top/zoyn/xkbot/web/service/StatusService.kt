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

/**
 * Bot 实例信息（高层视图）。每条记录对应一个独立的 OneBot 物理连接。
 *
 * @property id 当前握手得到的 selfId；从未握手返回 0。
 * @property platform 平台标识（onebot11 等）。
 * @property sessionLabel 物理连接唯一标签，例如 `forward:ws://...` / `reverse:127.0.0.1:8080:/onebot`。
 * @property connectionType `forward` / `reverse`。
 * @property connected 物理连接是否就绪。
 * @property lastHeartbeatAgoMs 距离最近一次 heartbeat 多少毫秒；从未收到为 null。
 * @property canReconnect Web 控制台是否可触发主动重连（仅正向 WS 为 true）。
 */
@Serializable
public data class BotInfo(
    val id: Long,
    val platform: String,
    val sessionLabel: String = "",
    val connectionType: String = "",
    val connected: Boolean = false,
    val lastHeartbeatAgoMs: Long? = null,
    val canReconnect: Boolean = false,
    /** `connection`（正向）/ `listener`（反向监听器占位）/ `inbound`（反向上游会话）。 */
    val role: String = "connection",
    /** inbound 所属监听器的 sessionLabel。 */
    val listenerLabel: String? = null,
    /** 该连接来自哪个管理 profile。 */
    val profileId: String? = null,
    /** inbound 的对端地址。 */
    val remoteAddress: String? = null,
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

    public fun bots(): List<BotInfo> = botsProvider()
}
