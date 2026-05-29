package top.zoyn.xkbot.protocol.onebot

/**
 * 发送限流选项（协议层）。
 *
 * 独立于 config-impl 定义，保持协议层不反向依赖配置模块；由上层（BootstrapMain）从
 * `XkBotConfig` 转换后传入 [OneBotAdapter.addForwardWs] / [OneBotAdapter.addReverseWs]。
 *
 * @param enabled 是否启用发送限流；false 时不包装 [RateLimitedActionSender]，零开销
 * @param perSecond 每秒平均发送条数上限，必须 > 0
 * @param burst 允许的突发条数（令牌桶容量），至少 1
 */
public data class SendRateLimitOptions(
    public val enabled: Boolean = true,
    public val perSecond: Double = 5.0,
    public val burst: Int = 10,
) {
    public companion object {
        /** 不限流。 */
        public val DISABLED: SendRateLimitOptions = SendRateLimitOptions(enabled = false)
    }
}
