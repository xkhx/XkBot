package top.zoyn.xkbot.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.tree.ArgumentCommandNode
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.LiteralCommandNode
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry

/**
 * 命令帮助文本生成器。
 *
 * - [renderOverview] 返回当前用户有权限的命令列表，格式 `/name - 描述`
 * - [renderTree] 递归输出某个命令的子树为多行文本
 */
public object HelpFormatter {

    /** 列出所有顶层命令名。 */
    public fun listAll(dispatcher: CommandDispatcher<CommandSource>): List<String> =
        dispatcher.root.children
            .filterIsInstance<LiteralCommandNode<CommandSource>>()
            .map { it.name }
            .sorted()

    /**
     * 渲染命令树。[name] 是顶层 literal 名；返回 null 表示该命令不存在。
     */
    public fun renderTree(dispatcher: CommandDispatcher<CommandSource>, name: String): String? {
        val node = dispatcher.root.children.firstOrNull { it.name == name } ?: return null
        val sb = StringBuilder()
        renderNode(sb, node, prefix = "/", depth = 0)
        return sb.toString().trimEnd()
    }

    /**
     * 渲染有权限的命令一览。
     *
     * 格式：`/name - 描述`（无描述时只显示 `/name`）。
     * [source] 用于权限过滤——只显示 source 有权限执行的命令。
     */
    public suspend fun renderOverview(dispatcher: CommandDispatcher<CommandSource>, source: CommandSource): String {
        val descriptions = CommandDescriptionRegistry.all()
        val rows = dispatcher.root.children
            .filterIsInstance<LiteralCommandNode<CommandSource>>()
            .filter { node ->
                // 检查节点的 requirement（Brigadier 的 requires predicate）
                node.canUse(source)
            }
            .sortedBy { it.name }
            .map { node ->
                val desc = descriptions[node.name]
                if (desc != null) "/${node.name} - $desc" else "/${node.name}"
            }
        return if (rows.isEmpty()) "（无可用命令）" else rows.joinToString("\n")
    }

    /**
     * 无权限过滤的总览（兼容旧调用，如控制台）。
     */
    public fun renderOverview(dispatcher: CommandDispatcher<CommandSource>): String {
        val descriptions = CommandDescriptionRegistry.all()
        val rows = dispatcher.root.children
            .filterIsInstance<LiteralCommandNode<CommandSource>>()
            .sortedBy { it.name }
            .map { node ->
                val desc = descriptions[node.name]
                if (desc != null) "/${node.name} - $desc" else "/${node.name}"
            }
        return if (rows.isEmpty()) "（无可用命令）" else rows.joinToString("\n")
    }

    private fun renderNode(
        sb: StringBuilder,
        node: CommandNode<CommandSource>,
        prefix: String,
        depth: Int,
    ) {
        val indent = "  ".repeat(depth)
        val label = when (node) {
            is LiteralCommandNode<CommandSource> -> "${prefix}${node.name}"
            is ArgumentCommandNode<CommandSource, *> -> "${prefix}<${node.name}>"
            else -> "${prefix}${node.name}"
        }
        sb.append(indent).append(label).append('\n')

        // 子节点按字典序输出，literal 优先于 argument
        val children = node.children.sortedWith(
            compareBy({ if (it is LiteralCommandNode<*>) 0 else 1 }, { it.name }),
        )
        for (child in children) {
            renderNode(sb, child, prefix = "", depth = depth + 1)
        }
    }
}
