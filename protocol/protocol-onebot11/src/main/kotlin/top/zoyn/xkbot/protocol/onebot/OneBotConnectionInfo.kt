package top.zoyn.xkbot.protocol.onebot

/**
 * OneBot 物理连接的对外只读快照。
 *
 * 给 Web 控制台 / 诊断脚本读取，避免直接暴露 [OneBotConnection] 内部接口。
 *
 * @property sessionLabel 唯一标识，例如 `forward:ws://...` / `reverse:127.0.0.1:8080:/onebot`
 * @property connectionType 物理类型：FORWARD（主动连接）/ REVERSE（监听）
 * @property isConnected 当前是否已建立物理连接（不一定握手完成）
 * @property botId 最近一次握手成功的 selfId；从未握手为 null
 * @property lastHeartbeatAtMs 最近一次收到 OneBot heartbeat 元事件的 epochMillis；从未收到为 0
 * @property canReconnect 是否支持主动重连（正向 WS / 反向入站会话）
 * @property role 这条记录代表什么：`connection`（正向连接）、`listener`（反向监听器本身，
 *   没有任何入站会话）或 `inbound`（某一条反向上游会话）
 * @property listenerLabel 入站会话所属的监听器 sessionLabel；非 inbound 为 null
 * @property remoteAddress 对端地址（仅入站会话）
 */
public data class OneBotConnectionInfo(
    val sessionLabel: String,
    val connectionType: ConnectionType,
    val isConnected: Boolean,
    val botId: Long?,
    val lastHeartbeatAtMs: Long,
    val canReconnect: Boolean,
    /** 管理 profile 的稳定 ID；旧的启动期 builder 连接为 null。 */
    val profileId: String? = null,
    /** 控制台显示名称。 */
    val name: String? = null,
    /** 正向 URL；反向连接为 null。 */
    val url: String? = null,
    /** 反向监听配置；正向连接为 null。 */
    val host: String? = null,
    val port: Int? = null,
    val path: String? = null,
    /** 仅表示凭据是否已设置，不暴露凭据内容。 */
    val tokenConfigured: Boolean = false,
    /** `connection` / `listener` / `inbound`，见类注释。 */
    val role: String = ROLE_CONNECTION,
    /** 入站会话所属监听器的 sessionLabel。 */
    val listenerLabel: String? = null,
    /** 入站会话的对端地址（`host:port`）。 */
    val remoteAddress: String? = null,
) {
    public companion object {
        public const val ROLE_CONNECTION: String = "connection"
        public const val ROLE_LISTENER: String = "listener"
        public const val ROLE_INBOUND: String = "inbound"
    }
}

/**
 * [OneBotAdapter.reconnect] 的结果。
 */
public sealed interface ReconnectResult {
    /** 已发出重连指令；不保证后续连接握手成功。 */
    public data object Success : ReconnectResult

    /** 找不到 sessionLabel 对应的连接。 */
    public data object NotFound : ReconnectResult

    /** 连接类型不支持主动重连（如反向 WS 服务端）。 */
    public data object NotSupported : ReconnectResult

    /** 重连过程中发生异常。 */
    public data class Failed(public val cause: Throwable) : ReconnectResult
}
