package top.zoyn.xkbot.permission.luckperms.lp.lpstub

import me.lucko.luckperms.common.locale.TranslationManager
import me.lucko.luckperms.common.sender.SenderFactory
import net.kyori.adventure.text.Component
import net.luckperms.api.util.Tristate
import top.zoyn.xkbot.permission.luckperms.lp.BotConsoleSender
import top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsPlugin
import java.util.UUID

/**
 * 把自家 [BotConsoleSender] 包装成 LP 内部 `Sender`，对应 LP standalone 的 `StandaloneSenderFactory`。
 *
 * **类加载约束**: 本类由 lp-CL 加载（`SenderFactory` / `Component` / `Tristate` 都在 lp-CL）。
 */
internal class BotSenderFactory(plugin: BotLuckPermsPlugin) :
    SenderFactory<BotLuckPermsPlugin, BotConsoleSender>(plugin) {

    override fun getName(sender: BotConsoleSender): String = sender.getName()

    override fun getUniqueId(sender: BotConsoleSender): UUID = sender.getUniqueId()

    override fun sendMessage(sender: BotConsoleSender, message: Component) {
        // 与 standalone 一致: 先按 sender locale 渲染翻译再发送。
        val rendered: Component = TranslationManager.render(message, sender.getLocale())
        sender.sendMessage(rendered)
    }

    override fun getPermissionValue(sender: BotConsoleSender, node: String): Tristate =
        sender.getPermissionValue(node)

    override fun hasPermission(sender: BotConsoleSender, node: String): Boolean =
        sender.hasPermission(node)

    override fun performCommand(sender: BotConsoleSender, command: String) {
        // M6b-4: 把命令路由回框架 CommandSystem。本阶段空实现。
    }

    override fun isConsole(sender: BotConsoleSender): Boolean = sender.isConsole()

    override fun shouldSplitNewlines(sender: BotConsoleSender): Boolean = true
}
