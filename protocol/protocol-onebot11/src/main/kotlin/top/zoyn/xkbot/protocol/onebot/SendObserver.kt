package top.zoyn.xkbot.protocol.onebot

/**
 * 消息发送结果观察者（Web 控制台「今日发 / 失败」计数用）。
 *
 * 覆盖 [OneBotBotClient] 的全部发送入口：`send_private_msg`、`send_group_msg`、`send_msg`、
 * `send_group_forward_msg`、`send_private_forward_msg`。插件经 `context.bot`、`event.reply`、
 * `event.client` 发出的消息最终都走到这里。
 *
 * - `ok = true`：上游返回 `status=ok`
 * - `ok = false`：上游返回失败状态（含会抛 [top.zoyn.xkbot.api.bot.BotActionException] 的合并转发）、
 *   响应格式异常、超时或网络异常
 * - 协程被取消（非超时）不计数
 *
 * 回调在发送协程里同步执行，不应阻塞；抛出的异常会被吞掉。
 *
 * @param selfId 发送方 Bot 的 QQ 号；握手完成前为 0
 */
public fun interface SendObserver {
    public fun onSend(selfId: Long, action: String, ok: Boolean)
}
