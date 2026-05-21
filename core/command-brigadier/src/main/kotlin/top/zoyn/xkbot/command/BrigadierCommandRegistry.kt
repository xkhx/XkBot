package top.zoyn.xkbot.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.exceptions.CommandSyntaxException
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ExecuteResult
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.cooldown.Cooldown
import top.zoyn.xkbot.api.command.cooldown.CooldownEngine
import top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry
import top.zoyn.xkbot.api.command.cooldown.CooldownNodeRegistry
import top.zoyn.xkbot.api.command.cooldown.CooldownRuleSpec
import top.zoyn.xkbot.api.command.cooldown.NodeCoolingHandler
import top.zoyn.xkbot.api.command.cooldown.PredictResult
import top.zoyn.xkbot.api.command.cooldown.RuleHandle
import top.zoyn.xkbot.api.event.CooldownHitEvent
import top.zoyn.xkbot.api.event.CooldownPassEvent
import top.zoyn.xkbot.api.event.EventBus

/**
 * 默认命令注册中心。
 *
 * Brigadier 自身没有「卸载节点」概念，所以注册句柄通过反射删除 root children 中对应名字。
 *
 * 构造时自动注入 `/help` 命令: 
 * - `/help`: 列出所有顶层命令
 * - `/help <name>`: 列出指定命令的子树
 *
 * `execute` 实现 predict-then-commit: 先 parse → 收集 path 节点链上的所有冷却规则 → 调
 * [CooldownEngine.predict]；通过则统一 commit + 真正调底层 dispatcher.execute；任一桶拒绝则
 * 触发剩余时间最长的那条规则的 onCooling（节点未设置时兜底打印一行）。
 *
 * 当传入 [eventBus] 时，每次派发会发布 [CooldownPassEvent] / [CooldownHitEvent] 埋点事件。
 */
public class BrigadierCommandRegistry(
    private val eventBus: EventBus? = null,
) : CommandRegistry {

    private val dispatcher: CommandDispatcher<CommandSource> = CommandDispatcher()
    private val logger = LoggerFactory.getLogger(BrigadierCommandRegistry::class.java)

    init {
        dispatcher.root.addChild(buildHelpCommand())
        // 注册 help 的别名: 帮助
        dispatcher.root.addChild(buildHelpAliasCommand("帮助"))
        CommandDescriptionRegistry.registerAlias("帮助", "help")
    }

    override fun dispatcher(): CommandDispatcher<CommandSource> = dispatcher

    override fun register(node: LiteralCommandNode<CommandSource>): AutoCloseable {
        dispatcher.root.addChild(node)
        val name = node.name
        return AutoCloseable {
            // 先清节点冷却索引（递归整棵子树），再从 dispatcher 摘除
            clearCooldownsRecursively(node)
            removeChild(name)
        }
    }

    override suspend fun execute(payload: String, source: CommandSource): ExecuteResult {
        val parse = dispatcher.parse(payload, source)
        val nodes = parse.context.nodes
        if (nodes.isEmpty()) return ExecuteResult.NotMatched

        // 收集 path 上所有节点的内联冷却规则与具名共享冷却 + 命中时的 onCooling 回调
        val rules = mutableListOf<CooldownRuleSpec>()
        val shared = mutableListOf<Cooldown>()
        var nodeHandler: NodeCoolingHandler? = null
        for (parsedNode in nodes) {
            val cmdNode: CommandNode<CommandSource> = parsedNode.node
            rules += CooldownNodeRegistry.rulesOf(cmdNode)
            shared += CooldownNodeRegistry.sharedCooldownsOf(cmdNode)
            // 子节点的 handler 覆盖父节点（leaf-most wins）
            CooldownNodeRegistry.coolingHandlerOf(cmdNode)?.let { nodeHandler = it }
        }

        if (rules.isNotEmpty() || shared.isNotEmpty()) {
            when (val pre = CooldownEngine.predict(rules, shared, source)) {
                PredictResult.Pass -> {
                    CooldownEngine.commit(rules, shared, source)
                    publishPass(rules, shared, source, payload)
                }
                is PredictResult.Cooling -> {
                    publishHit(pre, source, payload)
                    triggerCoolingFeedback(source, pre, nodeHandler)
                    return ExecuteResult.Cooling(pre.remainMillis)
                }
            }
        }

        return try {
            ExecuteResult.Executed(dispatcher.execute(parse))
        } catch (ex: CommandSyntaxException) {
            // 如果最深匹配节点有子节点（用户输入了父命令但没给子命令/参数），
            // 自动生成命令菜单回复，而不是返回冷冰冰的语法错误。
            val deepestNode = nodes.lastOrNull()?.node
            if (deepestNode != null && deepestNode.children.isNotEmpty()) {
                val menu = buildCommandMenu(deepestNode, source, payload)
                if (menu != null) {
                    source.reply(menu)
                    return ExecuteResult.Executed(1)
                }
            }
            ExecuteResult.Failed(ex)
        } catch (ex: Throwable) {
            ExecuteResult.Failed(ex)
        }
    }

    private suspend fun publishPass(
        rules: List<CooldownRuleSpec>,
        shared: List<Cooldown>,
        source: CommandSource,
        payload: String,
    ) {
        val bus = eventBus ?: return
        // 标签策略: 取最后一条 rule（深度最大），或最后一条 shared cooldown。规则名 + 作用域。
        val (name, scope) = lastTag(rules, shared) ?: return
        runCatching {
            bus.publish(
                CooldownPassEvent(
                    ruleName = name,
                    scope = scope,
                    botId = resolveBotId(source),
                    command = payload,
                )
            )
        }.onFailure { logger.warn("发布 cooldown.pass 事件失败 rule={}", name, it) }
    }

    private suspend fun publishHit(
        cooling: PredictResult.Cooling,
        source: CommandSource,
        payload: String,
    ) {
        val bus = eventBus ?: return
        val handle = cooling.handle
        val (name, scope) = when (handle) {
            is RuleHandle.Inline -> handle.rule.name to handle.rule.scope.name
            is RuleHandle.Named -> handle.cooldown.name to "NAMED"
        }
        runCatching {
            bus.publish(
                CooldownHitEvent(
                    ruleName = name,
                    scope = scope,
                    botId = resolveBotId(source),
                    command = payload,
                    remainMillis = cooling.remainMillis,
                )
            )
        }.onFailure { logger.warn("发布 cooldown.hit 事件失败 rule={}", name, it) }
    }

    private fun lastTag(rules: List<CooldownRuleSpec>, shared: List<Cooldown>): Pair<String, String>? {
        val lastRule = rules.lastOrNull()
        if (lastRule != null) return lastRule.name to lastRule.scope.name
        val lastShared = shared.lastOrNull() ?: return null
        return lastShared.name to "NAMED"
    }

    private fun resolveBotId(source: CommandSource): Long {
        return (source as? MessageCommandSource)?.bot?.id ?: 0L
    }

    private suspend fun triggerCoolingFeedback(
        source: CommandSource,
        cooling: PredictResult.Cooling,
        nodeHandler: NodeCoolingHandler?,
    ) {
        val handle = cooling.handle
        // 优先节点级 handler（仅对 Inline 规则有效；Named 走 Cooldown 自身的 onCooling）
        if (handle is RuleHandle.Inline && nodeHandler != null) {
            runCatching { nodeHandler.invoke(source, handle.rule, cooling.remainMillis) }
                .onFailure { logger.warn("节点级 onCooling 抛异常 rule={}", handle.rule.name, it) }
            return
        }
        if (handle is RuleHandle.Named) {
            // 让具名 cooldown 自身的 onCooling 触发一次（通过 tryAcquire 的兼容路径，但只读 peek 完毕直接走）
            // 这里为了避免再消费一次，转而直接打默认提示
            runCatching { source.reply("命令冷却中，${cooling.remainMillis} ms 后再试") }
            return
        }
        // 未设置回调 → 兜底
        runCatching { source.reply("命令冷却中，${cooling.remainMillis} ms 后再试") }
    }

    private fun clearCooldownsRecursively(node: CommandNode<CommandSource>) {
        CooldownNodeRegistry.clear(node)
        for (child in node.children) {
            @Suppress("UNCHECKED_CAST")
            clearCooldownsRecursively(child as CommandNode<CommandSource>)
        }
    }

    private fun buildHelpCommand(): LiteralCommandNode<CommandSource> {
        CommandDescriptionRegistry.register("help", "查看可用命令列表")
        val help = LiteralArgumentBuilder.literal<CommandSource>("help")
            .executes { ctx ->
                val text = kotlinx.coroutines.runBlocking {
                    HelpFormatter.renderOverview(dispatcher, ctx.source)
                }
                kotlinx.coroutines.runBlocking { ctx.source.reply(text) }
                Command.SINGLE_SUCCESS
            }
        val nameArg = RequiredArgumentBuilder.argument<CommandSource, String>("name", StringArgumentType.word())
            .executes { ctx ->
                val name = StringArgumentType.getString(ctx, "name")
                val node = dispatcher.root.children.firstOrNull { it.name == name }
                val text = if (node != null) {
                    kotlinx.coroutines.runBlocking {
                        buildCommandMenu(node, ctx.source, name)
                    } ?: "/$name — 无子命令"
                } else {
                    "未找到命令: $name"
                }
                kotlinx.coroutines.runBlocking { ctx.source.reply(text) }
                Command.SINGLE_SUCCESS
            }
        help.then(nameArg)
        return help.build()
    }

    /** 构建 help 的别名命令（与 help 完全相同的行为）。 */
    private fun buildHelpAliasCommand(alias: String): LiteralCommandNode<CommandSource> {
        val node = LiteralArgumentBuilder.literal<CommandSource>(alias)
            .executes { ctx ->
                val text = kotlinx.coroutines.runBlocking {
                    HelpFormatter.renderOverview(dispatcher, ctx.source)
                }
                kotlinx.coroutines.runBlocking { ctx.source.reply(text) }
                Command.SINGLE_SUCCESS
            }
        val nameArg = RequiredArgumentBuilder.argument<CommandSource, String>("name", StringArgumentType.word())
            .executes { ctx ->
                val name = StringArgumentType.getString(ctx, "name")
                val cmdNode = dispatcher.root.children.firstOrNull { it.name == name }
                val text = if (cmdNode != null) {
                    kotlinx.coroutines.runBlocking {
                        buildCommandMenu(cmdNode, ctx.source, name)
                    } ?: "/$name — 无子命令"
                } else {
                    "未找到命令: $name"
                }
                kotlinx.coroutines.runBlocking { ctx.source.reply(text) }
                Command.SINGLE_SUCCESS
            }
        node.then(nameArg)
        return node.build()
    }

    /**
     * 为有子命令但没有 executes 的节点生成**分层**命令菜单。
     *
     * 只展示当前节点的直接子命令（一级），不展开更深层级。
     * 如果子节点还有更深的子节点且自身没有 executes，追加 `...` 提示。
     *
     * 格式: 
     * ```
     * XkBot > xi group 命令菜单
     *   /xi group info (i) <target> - 查看群信息
     *   /xi group set ...
     *   /xi group kick <target> - 踢出成员
     * ```
     *
     * 只展示当前 source 有权限的子命令。全部无权限时返回 null。
     */
    private suspend fun buildCommandMenu(
        node: CommandNode<CommandSource>,
        source: CommandSource,
        payload: String,
    ): String? {
        val menuPath = payload.trim()
        val children = node.children
            .filter { it.canUse(source) }
            .filter { !isAliasNode(menuPath, it) }
            .sortedWith(compareBy({ if (it is LiteralCommandNode<*>) 0 else 1 }, { it.name }))
        if (children.isEmpty()) return null

        val sb = StringBuilder()
        sb.append("XkBot > ").append(menuPath).append(" 命令菜单")
        for (child in children) {
            sb.append('\n').append("  /").append(menuPath).append(' ')
            // 节点标签
            val childLabel = if (child is LiteralCommandNode<*>) child.name else "<${child.name}>"
            sb.append(childLabel)
            // 别名合并
            val aliasText = findAliasesForChild(menuPath, child)
            if (aliasText != null) sb.append(" (").append(aliasText).append(')')
            // 子节点展示策略:
            // - 有 literal 子节点 → 还有下级菜单，显示 ...
            // - 只有 argument 子节点 → 内联显示参数 <name>
            // - 无子节点 → 叶子命令，什么都不追加
            val hasLiteralChildren = child.children.any { it is LiteralCommandNode<*> }
            val hasArgChildren = child.children.any { it !is LiteralCommandNode<*> }
            if (hasLiteralChildren) {
                sb.append(" ...")
            } else if (hasArgChildren) {
                appendInlineArgs(sb, child)
            }
            // 描述
            val path = "$menuPath/${child.name}"
            val desc = CommandDescriptionRegistry.get(path)
            if (desc != null) sb.append(" - ").append(desc)
        }
        return sb.toString()
    }

    /** 内联追加直接 argument 子节点（如 `<id>`），用于叶子命令的参数展示。 */
    private fun appendInlineArgs(sb: StringBuilder, node: CommandNode<CommandSource>) {
        for (child in node.children) {
            if (child is LiteralCommandNode<*>) continue
            sb.append(" <").append(child.name).append('>')
            // 如果 argument 后面还有 argument，继续追加
            if (child.command == null && child.children.isNotEmpty()) {
                appendInlineArgs(sb, child)
            }
        }
    }

    /** 判断一个直接子节点是否是别名。 */
    private fun isAliasNode(menuPath: String, childNode: CommandNode<CommandSource>): Boolean {
        val childName = childNode.name ?: return false
        val path = "$menuPath/$childName"
        return CommandDescriptionRegistry.isAlias(path)
    }

    /** 查找子节点的别名列表，返回逗号分隔的短名；无别名返回 null。 */
    private fun findAliasesForChild(menuPath: String, child: CommandNode<CommandSource>): String? {
        val path = "$menuPath/${child.name}"
        val aliases = CommandDescriptionRegistry.aliasesOf(path)
        if (aliases.isEmpty()) return null
        return aliases.joinToString(", ") { it.substringAfterLast('/') }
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
