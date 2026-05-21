package top.zoyn.xkbot.console

import com.mojang.brigadier.Command
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.runBlocking
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.plugin.PluginDescription

/**
 * 控制台内置命令。每个函数返回一个 [LiteralCommandNode]，由 BootstrapMain 注册到全局 dispatcher。
 *
 * 也可以通过 [registerAll] 一次性把所有命令注册进来。
 */
public object ConsoleBuiltinCommands {

    /**
     * `plugins`: 列出已加载插件的 `id v<version> by <authors>`。
     */
    public fun plugins(
        descriptionsProvider: () -> List<PluginDescription>,
    ): LiteralCommandNode<CommandSource> {
        return LiteralArgumentBuilder.literal<CommandSource>("plugins")
            .executes { ctx ->
                val list = descriptionsProvider()
                val text = if (list.isEmpty()) {
                    "（无已加载插件）"
                } else {
                    list.joinToString("\n") { d ->
                        val authors = if (d.authors.isEmpty()) "" else " by " + d.authors.joinToString(", ")
                        "${d.id} v${d.version}$authors"
                    }
                }
                runBlocking { ctx.source.reply(text) }
                Command.SINGLE_SUCCESS
            }
            .build()
    }
}
