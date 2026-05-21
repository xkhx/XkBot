package top.zoyn.xkbot.permission.luckperms.lp.lpstub

import me.lucko.luckperms.common.api.LuckPermsApiProvider
import me.lucko.luckperms.common.event.AbstractEventBus
import top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsPlugin

/**
 * 占位 EventBus。LP standalone 同款: plugin 类型为 `Object`，[checkPlugin] 直接放行。
 *
 * M6b-4: 把 LP 事件桥接到框架 EventBus；本阶段仅满足 `AbstractLuckPermsPlugin.enable`
 * 中 `provideEventBus` 的契约。
 *
 * **类加载约束**: lp-CL。
 */
internal class BotEventBus(plugin: BotLuckPermsPlugin, apiProvider: LuckPermsApiProvider) :
    AbstractEventBus<Any>(plugin, apiProvider) {
    override fun checkPlugin(plugin: Any): Any = plugin
}
