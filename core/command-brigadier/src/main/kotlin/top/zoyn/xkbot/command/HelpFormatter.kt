package top.zoyn.xkbot.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.tree.ArgumentCommandNode
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.LiteralCommandNode
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.MenuEntry
import top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry

/**
 * 命令帮助文本生成器。
 *
 * - [renderOverview] 返回当前用户有权限的命令列表，格式 `/name - 描述`
 * - [renderTree] 递归输出某个命令的子树为多行文本
 * - [overviewEntries] 返回结构化的命令总览数据（给图片菜单渲染用）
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
     * 格式: 
     * ```
     * ── 命令菜单 ──
     * ├─ /name (别名1, 别名2) — 描述
     * ├─ /name2 — 描述
     * ╰─ /name3 — 描述
     * ```
     *
     * 别名命令不单独列出。[source] 用于权限过滤。
     */
    public suspend fun renderOverview(dispatcher: CommandDispatcher<CommandSource>, source: CommandSource): String {
        val descriptions = CommandDescriptionRegistry.all()
        val nodes = dispatcher.root.children
            .filterIsInstance<LiteralCommandNode<CommandSource>>()
            .filter { node -> node.canUse(source) }
            .filter { node -> !CommandDescriptionRegistry.isAlias(node.name) }
            .sortedBy { it.name }
        if (nodes.isEmpty()) return "（无可用命令）"
        val sb = StringBuilder("── 命令菜单 ──")
        for ((index, node) in nodes.withIndex()) {
            val isLast = index == nodes.size - 1
            val prefix = if (isLast) "\n╰─ " else "\n├─ "
            sb.append(prefix).append(formatCommandLine(node.name, descriptions))
        }
        return sb.toString()
    }

    /**
     * 无权限过滤的总览（兼容控制台等场景）。
     */
    public fun renderOverview(dispatcher: CommandDispatcher<CommandSource>): String {
        val descriptions = CommandDescriptionRegistry.all()
        val nodes = dispatcher.root.children
            .filterIsInstance<LiteralCommandNode<CommandSource>>()
            .filter { node -> !CommandDescriptionRegistry.isAlias(node.name) }
            .sortedBy { it.name }
        if (nodes.isEmpty()) return "（无可用命令）"
        val sb = StringBuilder("── 命令菜单 ──")
        for ((index, node) in nodes.withIndex()) {
            val isLast = index == nodes.size - 1
            val prefix = if (isLast) "\n╰─ " else "\n├─ "
            sb.append(prefix).append(formatCommandLine(node.name, descriptions))
        }
        return sb.toString()
    }

    /**
     * 结构化命令总览：有权限过滤，给图片菜单渲染用。
     *
     * 与 [renderOverview] 同样的过滤规则（权限 + 排除别名），但返回 [MenuEntry] 列表而非文本，
     * 便于渲染器自由排版。空列表表示无可用命令。
     */
    public suspend fun overviewEntries(
        dispatcher: CommandDispatcher<CommandSource>,
        source: CommandSource,
    ): List<MenuEntry> {
        val descriptions = CommandDescriptionRegistry.all()
        return dispatcher.root.children
            .filterIsInstance<LiteralCommandNode<CommandSource>>()
            .filter { node -> node.canUse(source) }
            .filter { node -> !CommandDescriptionRegistry.isAlias(node.name) }
            .sortedBy { it.name }
            .map { node ->
                MenuEntry(
                    command = node.name,
                    aliases = CommandDescriptionRegistry.aliasesOf(node.name),
                    description = descriptions[node.name],
                )
            }
    }

    private fun formatCommandLine(name: String, descriptions: Map<String, String>): String {
        val aliases = CommandDescriptionRegistry.aliasesOf(name)
        val desc = descriptions[name]
        return buildString {
            append('/').append(name)
            if (aliases.isNotEmpty()) {
                append(" (").append(aliases.joinToString(", ")).append(')')
            }
            if (desc != null) {
                append(" — ").append(desc)
            }
        }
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
