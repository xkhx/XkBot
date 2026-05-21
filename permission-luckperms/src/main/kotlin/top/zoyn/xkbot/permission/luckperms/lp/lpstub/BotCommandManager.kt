package top.zoyn.xkbot.permission.luckperms.lp.lpstub

import me.lucko.luckperms.common.command.CommandManager
import top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsPlugin

/**
 * 阶段 6b-2-B 占位: 仅 super 构造。
 *
 * LP `CommandManager` 的实际命令路由（`/lp` 等）会在 M6b-4 接到框架 Brigadier，
 * 本阶段暴露给 `AbstractLuckPermsPlugin.registerCommands` 用以满足生命周期契约。
 *
 * **类加载约束**: lp-CL。
 */
internal class BotCommandManager(plugin: BotLuckPermsPlugin) : CommandManager(plugin)
