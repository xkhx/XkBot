package top.zoyn.xkbot.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.runBlocking
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource

/**
 * 默认命令注册中心。
 *
 * Brigadier 自身没有「卸载节点」概念，所以注册句柄通过反射删除 root children 中对应名字。
 *
 * 构造时自动注入 `/help` 命令：
 * - `/help`：列出所有顶层命令
 * - `/help <name>`：列出指定命令的子树
 */
public class BrigadierCommandRegistry : CommandRegistry {

    private val dispatcher: CommandDispatcher<CommandSource> = CommandDispatcher()

    init {
        dispatcher.root.addChild(buildHelpCommand())
    }

    override fun dispatcher(): CommandDispatcher<CommandSource> = dispatcher

    override fun register(node: LiteralCommandNode<CommandSource>): AutoCloseable {
        dispatcher.root.addChild(node)
        val name = node.name
        return AutoCloseable { removeChild(name) }
    }

    private fun buildHelpCommand(): LiteralCommandNode<CommandSource> {
        val help = LiteralArgumentBuilder.literal<CommandSource>("help")
            .executes { ctx ->
                val text = HelpFormatter.renderOverview(dispatcher)
                runBlocking { ctx.source.reply(text) }
                Command.SINGLE_SUCCESS
            }
        val nameArg = RequiredArgumentBuilder.argument<CommandSource, String>("name", StringArgumentType.word())
            .executes { ctx ->
                val name = StringArgumentType.getString(ctx, "name")
                val tree = HelpFormatter.renderTree(dispatcher, name)
                val text = tree ?: "未找到命令：$name"
                runBlocking { ctx.source.reply(text) }
                Command.SINGLE_SUCCESS
            }
        help.then(nameArg)
        return help.build()
    }

    private fun removeChild(name: String) {
        val rootField = dispatcher.root.javaClass.superclass.getDeclaredField("children")
        rootField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val children = rootField.get(dispatcher.root) as MutableMap<String, *>
        children.remove(name)

        val literals = dispatcher.root.javaClass.superclass.getDeclaredField("literals")
        literals.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (literals.get(dispatcher.root) as MutableMap<String, *>).remove(name)
    }
}
