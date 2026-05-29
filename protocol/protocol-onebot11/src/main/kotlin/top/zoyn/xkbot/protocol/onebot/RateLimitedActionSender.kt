package top.zoyn.xkbot.protocol.onebot

import kotlinx.serialization.json.JsonElement

/**
 * 给 [OneBotActionSender] 套一层发送限流的装饰器。
 *
 * 仅对**消息发送**类动作（action 名以 `send_` 开头，如 `send_group_msg` / `send_private_msg` /
 * `send_group_forward_msg` / `send_private_forward_msg`）做令牌桶节流；查询（`get_*`）与管理
 * （`set_group_ban` 等）动作直通，不受限流影响——它们既不会触发风控，也不应被发送积压拖慢。
 *
 * 限流发生在转发给 [delegate] **之前**，因此 [delegate] 内部的响应超时（如正向 WS 的 15s）
 * 不会把排队等待算进去。
 */
internal class RateLimitedActionSender(
    private val delegate: OneBotActionSender,
    private val limiter: SendRateLimiter,
) : OneBotActionSender {

    override suspend fun sendAction(action: OneBotAction<*>): JsonElement {
        if (isSendAction(action.action)) {
            limiter.acquire()
        }
        return delegate.sendAction(action)
    }

    private fun isSendAction(action: String): Boolean = action.startsWith("send_")
}
