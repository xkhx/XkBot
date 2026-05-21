package top.zoyn.xkbot.permission.luckperms.lp.lpstub

import me.lucko.luckperms.common.context.manager.SimpleContextManager
import top.zoyn.xkbot.permission.luckperms.lp.BotConsoleSender
import top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsPlugin
import java.util.UUID

/**
 * 阶段 6b-2-B 占位: 用 [BotConsoleSender] 同时充当 subject 与 player 类型。
 *
 * M6b-3: 注册 `bot:<id>` / `group:<gid>` / `channel:<type>` ContextCalculator 时，
 * subject 类型升级为 framework `CommandSource`。
 *
 * **类加载约束**: lp-CL。
 */
internal class BotContextManager(plugin: BotLuckPermsPlugin) :
    SimpleContextManager<BotConsoleSender, BotConsoleSender>(
        plugin,
        BotConsoleSender::class.java,
        BotConsoleSender::class.java,
    ) {
    override fun getUniqueId(player: BotConsoleSender): UUID = player.getUniqueId()
}
