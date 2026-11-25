package top.zoyn.xkbot.protocol.qqbot

import top.zoyn.xkbot.api.qqbot.QqPlatform

/** 事件接收方式。 */
public enum class QqReceiveMode {
    /** 主动连接官方 WebSocket 网关，无需公网与证书。 */
    WEBSOCKET,

    /** 由平台回调本机的 HTTP 服务（需公网 HTTPS，端口 80/443/8080/8443）。 */
    WEBHOOK,
}

/**
 * 连接配置。
 *
 * [clientSecret] 只用于换取 access token 与 Webhook 验签，不写入日志与诊断快照。
 */
public data class QqBotProfile(
    /** 运行期配置 ID（控制台生成），与协议无关。 */
    public val id: String,
    public val name: String,
    /** 机器人 AppID，纯数字字符串；同时用作框架内的 [top.zoyn.xkbot.api.bot.Bot.id]。 */
    public val appId: String,
    public val clientSecret: String,
    public val receiveMode: QqReceiveMode = QqReceiveMode.WEBSOCKET,
    /** 订阅的 intents 位；默认群 + 单聊。 */
    public val intents: Int = QqPlatform.INTENT_GROUP_AND_C2C,
    /** Webhook 监听地址（[QqReceiveMode.WEBHOOK] 时生效）。 */
    public val webhookHost: String = "0.0.0.0",
    public val webhookPort: Int = 0,
    public val webhookPath: String = "/qqbot/callback",
    /** 被动回复窗口过期后是否允许发主动消息。 */
    public val allowActiveMessage: Boolean = false,
    /** 官方不支持的段（表情、戳一戳等）是否降级为文本。 */
    public val degradeUnsupported: Boolean = true,
    /** 开放 API 根地址，默认官方域名，便于沙箱/私有代理时覆盖。 */
    public val apiBase: String = DEFAULT_API_BASE,
) {
    /** Bot 在框架内的数字 ID。 */
    public val botId: Long get() = appId.toLongOrNull() ?: 0L

    init {
        require(appId.isNotBlank()) { "AppID 不能为空" }
        require(clientSecret.isNotEmpty()) { "AppSecret 不能为空" }
        if (receiveMode == QqReceiveMode.WEBHOOK) {
            require(webhookPort in 1..65535) { "Webhook 端口需在 1-65535 之间，当前 $webhookPort" }
            require(webhookPath.startsWith("/")) { "Webhook 路径需以 / 开头，当前 $webhookPath" }
        }
    }

    public companion object {
        public const val DEFAULT_API_BASE: String = "https://api.bot.qq.com"
    }
}
