package top.zoyn.xkbot.permission.luckperms.lp.lpstub

import me.lucko.luckperms.common.plugin.LuckPermsPlugin
import me.lucko.luckperms.common.plugin.util.AbstractConnectionListener

/**
 * 占位 connection listener。LP standalone 用 dummy 实现: 
 * QQ Bot 没有"玩家上线/下线"概念，本类等价处理。
 *
 * **类加载约束**: lp-CL。
 */
internal class BotDummyConnectionListener(plugin: LuckPermsPlugin) : AbstractConnectionListener(plugin)
