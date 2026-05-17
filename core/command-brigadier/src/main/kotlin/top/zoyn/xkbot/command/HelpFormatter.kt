package top.zoyn.xkbot.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.tree.ArgumentCommandNode
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.LiteralCommandNode
import top.zoyn.xkbot.api.command.CommandSource

/**
 * 命令帮助文本生成器。
 *
 * - [listAll] 返回所有顶层 literal 名（按字典序）
 * - [renderTree] 递归输出某个命令的子树为多行文本
 * - 节点本身可执行（`command != null`）会附 `[可执行]` 后缀
 *
 * 不依赖 Brigadier `getUsage` 的 ASCII 模板，直接遍历 [CommandNode.getChildren] 自绘，便于
 * 后续统一中文化与添加子命令注释。对应 PLAN 6.2 节"帮助文档：从 dispatcher 反射节点树自动生成"。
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
     * 渲染整个 dispatcher 的所有顶层命令一览（每条只列名 + 是否可执行）。
     */
    public fun renderOverview(dispatcher: CommandDispatcher<CommandSource>): String {
        val rows = dispatcher.root.children
            .filterIsInstance<LiteralCommandNode<CommandSource>>()
            .sortedBy { it.name }
            .map { node ->
                val mark = if (node.command != null) " [可执行]" else ""
                "/${node.name}$mark"
            }
        return if (rows.isEmpty()) "（无已注册命令）" else "可用命令：\n" + rows.joinToString("\n")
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
        val mark = if (node.command != null) " [可执行]" else ""
        sb.append(indent).append(label).append(mark).append('\n')

        // 子节点按字典序输出，literal 优先于 argument
        val children = node.children.sortedWith(
            compareBy({ if (it is LiteralCommandNode<*>) 0 else 1 }, { it.name }),
        )
        for (child in children) {
            renderNode(sb, child, prefix = "", depth = depth + 1)
        }
    }
}
