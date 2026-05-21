package top.zoyn.xkbot.permission.luckperms.lp.lpstub

import me.lucko.luckperms.common.messaging.InternalMessagingService
import me.lucko.luckperms.common.messaging.MessagingFactory
import top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsPlugin

/**
 * 占位 MessagingFactory。LP standalone 直接调 super，让 LP 自己根据 `messaging-service` 配置
 * 选择 `auto` / `redis` / `nats` / `rabbitmq` 等。本阶段保持同样行为。
 *
 * M6b-4: 对接框架级多 Bot 消息同步时再扩展（很可能仍是 NoOp，单进程多 Bot 不需要 IPC）。
 *
 * **类加载约束**: lp-CL。
 */
internal class BotMessagingFactory(plugin: BotLuckPermsPlugin) : MessagingFactory<BotLuckPermsPlugin>(plugin) {
    override fun getServiceFor(messagingType: String): InternalMessagingService? =
        super.getServiceFor(messagingType)
}
