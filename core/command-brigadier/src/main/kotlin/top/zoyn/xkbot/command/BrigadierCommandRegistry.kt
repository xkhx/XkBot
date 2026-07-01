package top.zoyn.xkbot.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.exceptions.CommandSyntaxException
import com.mojang.brigadier.tree.CommandNode
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.ExecuteResult
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.MenuEntry
import top.zoyn.xkbot.api.command.MenuRenderer
import top.zoyn.xkbot.api.command.audit.CommandAuditSink
import top.zoyn.xkbot.api.command.audit.CommandSourceKind
import top.zoyn.xkbot.api.command.cooldown.Cooldown
import top.zoyn.xkbot.api.command.cooldown.CooldownEngine
import top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry
import top.zoyn.xkbot.api.command.dsl.FlagDef
import top.zoyn.xkbot.api.command.dsl.FlagRegistry
import top.zoyn.xkbot.api.command.cooldown.CooldownNodeRegistry
import top.zoyn.xkbot.api.command.cooldown.CooldownRuleSpec
import top.zoyn.xkbot.api.command.cooldown.NodeCoolingHandler
import top.zoyn.xkbot.api.command.cooldown.PredictResult
import top.zoyn.xkbot.api.command.cooldown.RuleHandle
import top.zoyn.xkbot.api.event.CooldownHitEvent
import top.zoyn.xkbot.api.event.CooldownPassEvent
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.GroupMessageEvent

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
 *
 * 当 [auditSinkProvider] 返回非 null 时，每次派发末尾会上报一条 `command.dispatch` 审计——
 * 把 QQ 群消息触发的命令、控制台 stdin、Web 命令执行页全部统一到审计页里（NotMatched 不上报）。
 * 用 supplier 而非直接传 sink 是为了支持装配方"延迟接入"——审计服务（在 web-console 模块）通常
 * 在 `BrigadierCommandRegistry` 之后才构造完成。
 */
public class BrigadierCommandRegistry(
    private val eventBus: EventBus? = null,
    private val auditSinkProvider: () -> CommandAuditSink? = { null },
    /**
     * 命令菜单图片渲染器；null 表示不支持图片菜单（始终走文字）。
     * 由装配方（app 层）注入 image-render 的实现。
     */
    private val menuRenderer: MenuRenderer? = null,
    /**
     * 运行时读取「是否用图片菜单」。每次 `/help` 执行时调用，便于配置热更后立即生效。
     * 仅当返回 true **且** [menuRenderer] 非 null 时才尝试图片，渲染失败仍回退文字。
     */
    private val useImageMenu: () -> Boolean = { false },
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

    /**
     * 保护 dispatcher 节点树的写操作（register / removeChild）与并发执行不出现 CME。
     *
     * Brigadier 的 parse/execute 内部不加锁，但读多写少的场景下加锁能避免 register/卸载
     * 期间的并发修改异常。
     */
    private val mutationLock = Any()

    override fun register(node: LiteralCommandNode<CommandSource>): AutoCloseable {
        synchronized(mutationLock) {
            dispatcher.root.addChild(node)
        }
        val name = node.name
        return AutoCloseable {
            synchronized(mutationLock) {
                // 先清节点冷却索引和 flag 注册（递归整棵子树），再从 dispatcher 摘除
                clearCooldownsRecursively(node)
                clearFlagsRecursively(node)
                removeChild(name)
            }
        }
    }

    override suspend fun execute(payload: String, source: CommandSource): ExecuteResult {
        val startNanos = System.nanoTime()

        // --- Flag 预处理 ---
        // 从第一个 token 找到顶层命令节点，递归收集整棵子树声明的 flags
        val firstToken = payload.trimStart().split(' ', limit = 2).first()
        val rootCmd = dispatcher.root.getChild(firstToken)
        val declaredFlags = if (rootCmd != null) FlagRegistry.collectAll(rootCmd) else emptyMap()
        val (cleanPayload, extractedFlags) = if (declaredFlags.isNotEmpty()) {
            extractFlags(payload, declaredFlags.values)
        } else {
            payload to emptyMap()
        }
        source.setFlags(extractedFlags)

        val parse = dispatcher.parse(cleanPayload, source)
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
                    val result = ExecuteResult.Cooling(pre.remainMillis)
                    recordAudit(source, payload, result)
                    return result
                }
            }
        }

        val result: ExecuteResult = try {
            // 记录框架开销耗时（flag提取 + parse + 冷却判定）
            CommandStats.recordLatency(System.nanoTime() - startNanos)
            val exit = dispatcher.execute(parse)
            // 记录命令执行统计：别名解析为主命令名，避免主命令和别名分别统计
            val primaryName = CommandDescriptionRegistry.resolveAlias(firstToken) ?: firstToken
            CommandStats.record(primaryName)
            ExecuteResult.Executed(exit)
        } catch (ex: CommandSyntaxException) {
            // 菜单 vs 错误的判断：
            // - reader 已读完 → 用户输入完整但 parse 没到叶子（缺子命令/参数）→ 显示菜单
            // - reader 还有未读字符 → 有具体错误（参数类型错/值越界/多余参数/未知子命令）
            //   → 不显示菜单，让 MessageDispatcher 翻译错误后回复用户
            val readerExhausted = !parse.reader.canRead()
            if (readerExhausted) {
                val menuNode = findMenuNode(nodes)
                if (menuNode != null) {
                    val menuPath = buildMenuPath(nodes, menuNode)
                    val menu = buildCommandMenu(menuNode, source, menuPath)
                    if (menu != null) {
                        replyMenuTextOrImage(source, menuNode, menuPath, menu)
                        // 菜单展开仍算一次成功派发
                        ExecuteResult.Executed(1)
                    } else {
                        ExecuteResult.Failed(ex)
                    }
                } else {
                    ExecuteResult.Failed(ex)
                }
            } else {
                ExecuteResult.Failed(ex)
            }
        } catch (ex: Throwable) {
            ExecuteResult.Failed(ex)
        }
        recordAudit(source, payload, result)
        return result
    }

    /**
     * 把命令派发结果上报到 [auditSink]。NotMatched 不会到这里（execute 提前 return）。
     *
     * Source 推断: [MessageCommandSource] → `qq`；[ConsoleCommandSource] → `console`。
     * Sink 实现侧应当吞异常；这里再加一道 runCatching 防御。
     */
    private fun recordAudit(source: CommandSource, payload: String, result: ExecuteResult) {
        val sink = auditSinkProvider() ?: return
        val kind = when (source) {
            is MessageCommandSource -> CommandSourceKind.QQ
            is ConsoleCommandSource -> CommandSourceKind.CONSOLE
        }
        val sourceLabel = when (kind) {
            CommandSourceKind.QQ -> "qq"
            CommandSourceKind.CONSOLE -> "console"
        }
        // payload 截断 200 字符避免长文污染审计页
        val target = if (payload.length > 200) "${payload.take(200)}…" else payload
        // 给 QQ 来源补充 botId / 群号 / 发送者，便于审计追溯
        val targetWithCtx = when (source) {
            is MessageCommandSource -> {
                val botId = source.bot.id
                val sender = source.sender.qq
                val event = source.event
                val channel = if (event is GroupMessageEvent) {
                    "group=${event.groupId}"
                } else {
                    "private"
                }
                "bot=$botId $channel sender=$sender cmd=$target"
            }
            is ConsoleCommandSource -> "cmd=$target"
        }
        val (ok, message) = when (result) {
            is ExecuteResult.Executed -> true to "exit=${result.exitCode}"
            is ExecuteResult.Cooling -> false to "冷却中，剩余 ${result.remainMillis} ms"
            is ExecuteResult.Failed -> {
                val cause = result.cause
                false to "失败: ${cause.message ?: cause::class.simpleName}"
            }
            ExecuteResult.NotMatched -> return // 不会走到，留个兜底
        }
        runCatching {
            sink.record(sourceLabel, "command.dispatch", targetWithCtx, ok, message)
        }.onFailure { logger.warn("写命令审计失败 source={} payload={}", sourceLabel, payload, it) }
    }

    /**
     * 在 parse 结果的节点链中找到合适的菜单节点：从最深处向上找第一个有子节点的节点。
     */
    private fun findMenuNode(
        nodes: List<com.mojang.brigadier.context.ParsedCommandNode<CommandSource>>,
    ): CommandNode<CommandSource>? =
        nodes.map { it.node }.lastOrNull { it.children.isNotEmpty() }

    /**
     * 重建从 root 到 menuNode 的命令路径字符串（仅取 literal 节点）。
     */
    private fun buildMenuPath(
        nodes: List<com.mojang.brigadier.context.ParsedCommandNode<CommandSource>>,
        menuNode: CommandNode<CommandSource>,
    ): String {
        val pathNodes = mutableListOf<CommandNode<CommandSource>>()
        for (parsed in nodes) {
            pathNodes += parsed.node
            if (parsed.node === menuNode) break
        }
        return pathNodes
            .filterIsInstance<LiteralCommandNode<CommandSource>>()
            .joinToString(" ") { it.name }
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

    private fun clearFlagsRecursively(node: CommandNode<CommandSource>) {
        FlagRegistry.clear(node)
        for (child in node.children) {
            @Suppress("UNCHECKED_CAST")
            clearFlagsRecursively(child as CommandNode<CommandSource>)
        }
    }

    private fun buildHelpCommand(): LiteralCommandNode<CommandSource> {
        CommandDescriptionRegistry.register("help", "查看可用命令列表")
        // 不提供 /help <name>：用户直接发 /name（无参数 / 缺子命令时）会自动展示该命令的子菜单
        // 由 execute() 的 catch 分支处理（buildCommandMenu）。/help 仅保留无参总览。
        return LiteralArgumentBuilder.literal<CommandSource>("help")
            .executes { ctx ->
                kotlinx.coroutines.runBlocking { replyOverview(ctx.source) }
                Command.SINGLE_SUCCESS
            }
            .build()
    }

    /** 构建 help 的别名命令（仅总览，与 help 一致；无 <name> 参数）。 */
    private fun buildHelpAliasCommand(alias: String): LiteralCommandNode<CommandSource> {
        return LiteralArgumentBuilder.literal<CommandSource>(alias)
            .executes { ctx ->
                kotlinx.coroutines.runBlocking { replyOverview(ctx.source) }
                Command.SINGLE_SUCCESS
            }
            .build()
    }

    /**
     * 是否对当前 [source] 使用图片菜单：仅 `useImageMenu()` 返回 true、且 source 不是控制台时启用。
     *
     * 控制台 source 的 [CommandSource.reply] 仅能渲染文本，传给它的图片消息段会被
     * `Message.contentToString()` 渲染成 `[图片]` 占位（见 api/core-api Message.kt）。
     * 控制台用户看到 `[图片]` 不仅没用还会误以为是 bug，因此控制台总是走纯文字菜单。
     *
     * 图片菜单仅对群聊 / 私聊（[MessageCommandSource]）有意义；其它 source 类型当前
     * 也走文字以保持安全。
     */
    internal fun shouldUseImageMenu(source: CommandSource): Boolean {
        if (!useImageMenu()) return false
        return source is MessageCommandSource
    }

    /**
     * 回复命令总览。图片菜单开启且渲染成功时发图，否则回退文字。
     */
    private suspend fun replyOverview(source: CommandSource) {
        val renderer = menuRenderer
        if (renderer != null && shouldUseImageMenu(source)) {
            val entries: List<MenuEntry> = HelpFormatter.overviewEntries(dispatcher, source)
            if (entries.isNotEmpty()) {
                val image = renderer.renderOverview("命令菜单", entries)
                if (image != null) {
                    source.reply(top.zoyn.xkbot.api.message.Message(listOf(image)))
                    return
                }
            }
        }
        source.reply(HelpFormatter.renderOverview(dispatcher, source))
    }

    /**
     * 把 [buildCommandMenu] 生成的菜单文本回复给 source：图片菜单开启时优先用结构化
     * [MenuRenderer.renderCommandTree] 渲染（分组卡片，视觉清晰），失败回退 codeBlock
     * 风格 [MenuRenderer.renderTree]，再失败回退纯文字。
     *
     * 给「直接发 /name 自动展示菜单」的路径与 /help 总览路径共用同一套
     * 「图片优先 + 文字兜底」策略。
     *
     * @param menuNode 菜单挂载节点（用于收集结构化数据）
     * @param menuPath 菜单层级路径（不含 / 前缀），如 "draw"、"xi group"
     * @param menuText 已生成的多行菜单文本（fallback 用）
     */
    private suspend fun replyMenuTextOrImage(
        source: CommandSource,
        menuNode: CommandNode<CommandSource>,
        menuPath: String,
        menuText: String,
    ) {
        val renderer = menuRenderer
        if (renderer != null && shouldUseImageMenu(source)) {
            // 优先尝试结构化渲染
            val (entries, flags) = collectCommandTreeData(menuNode, source, menuPath)
            // 副标题：取**当前菜单节点**的描述（按 menuPath 完整路径查），如 "/xi group" 取
            // CommandDescriptionRegistry["xi/group"]。这样多级菜单各自有合适的子标题。
            val subtitle = CommandDescriptionRegistry.get(menuPath.replace(' ', '/'))
            val image = renderer.renderCommandTree(
                title = "/$menuPath",
                items = entries,
                subtitle = subtitle,
                flags = flags,
            )
            if (image != null) {
                source.reply(top.zoyn.xkbot.api.message.Message(listOf(image)))
                return
            }
            // 结构化失败：用旧的 codeBlock 兜底（多 fallback 一层，给字体异常等场景留余地）
            val fallbackImage = renderer.renderTree("/$menuPath", menuText)
            if (fallbackImage != null) {
                source.reply(top.zoyn.xkbot.api.message.Message(listOf(fallbackImage)))
                return
            }
        }
        source.reply(menuText)
    }

    /**
     * 从命令节点收集 [renderCommandTree] 需要的结构化数据：
     * - flags：当前节点本身声明的 flag（不递归子树）
     * - entries：当前节点的可见子命令，每条含 label / aliases / description / 子节点 flag
     *
     * label 规则与 [buildCommandMenu] 视觉对齐：literal 子节点显示名字 +（有 literal 子节点时）
     * `...` 提示更深层级；argument 子节点显示 `<name>`；literal 节点若只有 argument 子节点，
     * 把 argument 内联展示为 `<arg>`（比较少见的"叶子带参数"情况）。
     */
    private fun collectCommandTreeData(
        node: CommandNode<CommandSource>,
        source: CommandSource,
        menuPath: String,
    ): Pair<List<top.zoyn.xkbot.api.command.CommandTreeEntry>, List<top.zoyn.xkbot.api.command.MenuFlag>> {
        val registryPath = menuPath.replace(' ', '/')
        val flags = FlagRegistry.flagsOf(node)
            .sortedBy { it.name }
            .map { f ->
                top.zoyn.xkbot.api.command.MenuFlag(
                    name = f.name,
                    valueLabel = if (f.hasValue) "<${f.description.ifEmpty { f.name }}>" else null,
                    description = f.description,
                )
            }

        val children = node.children
            .filter { it.canUse(source) }
            .filter { !isAliasNode(registryPath, it) }
            .sortedWith(compareBy({ if (it is LiteralCommandNode<*>) 0 else 1 }, { it.name }))

        val entries = children.map { child ->
            val baseLabel = if (child is LiteralCommandNode<*>) child.name else "<${child.name}>"
            val hasLiteralChildren = child.children.any { it is LiteralCommandNode<*> }
            val hasArgChildren = child.children.any { it !is LiteralCommandNode<*> }
            val label = buildString {
                append(baseLabel)
                if (hasLiteralChildren) {
                    append(" ...")
                } else if (hasArgChildren) {
                    appendInlineArgsToBuilder(this, child)
                }
            }
            val aliasText = findAliasesForChild(registryPath, child)
            val aliases = aliasText?.split(", ")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
            val path = "$registryPath/${child.name}"
            val desc = CommandDescriptionRegistry.get(path)
            val childFlags = FlagRegistry.flagsOf(child)
                .sortedBy { it.name }
                .map { f ->
                    top.zoyn.xkbot.api.command.MenuFlag(
                        name = f.name,
                        valueLabel = if (f.hasValue) "<${f.description.ifEmpty { f.name }}>" else null,
                        description = f.description,
                    )
                }
            top.zoyn.xkbot.api.command.CommandTreeEntry(
                label = label,
                aliases = aliases,
                description = desc,
                flags = childFlags,
            )
        }
        return entries to flags
    }

    /** 把 argument 子节点内联追加到 [sb]，与 [appendInlineArgs] 行为一致，但写入任意 [StringBuilder]。 */
    private fun appendInlineArgsToBuilder(sb: StringBuilder, node: CommandNode<CommandSource>) {
        for (child in node.children) {
            if (child is LiteralCommandNode<*>) continue
            sb.append(" <").append(child.name).append('>')
            if (child.command == null && child.children.isNotEmpty()) {
                appendInlineArgsToBuilder(sb, child)
            }
        }
    }

    /**
     * 为有子命令但没有 executes 的节点生成**树形**命令菜单。
     *
     * 只展示当前节点的直接子命令（一级），不展开更深层级。
     * 如果子节点还有更深的子节点且自身没有 executes，追加 `...` 提示。
     *
     * 格式: 
     * ```
     * ── /xi group 命令菜单 ──
     * ├─ info (i) <target> — 查看群信息
     * ├─ set ...
     * ╰─ kick <target> — 踢出成员
     * ```
     *
     * 只展示当前 source 有权限的子命令。全部无权限时返回 null。
     */
    private suspend fun buildCommandMenu(
        node: CommandNode<CommandSource>,
        source: CommandSource,
        payload: String,
    ): String? {
        val displayPath = payload.trim()
        val registryPath = displayPath.replace(' ', '/')
        val children = node.children
            .filter { it.canUse(source) }
            .filter { !isAliasNode(registryPath, it) }
            .sortedWith(compareBy({ if (it is LiteralCommandNode<*>) 0 else 1 }, { it.name }))
        if (children.isEmpty()) return null

        val sb = StringBuilder()
        sb.append("── /").append(displayPath).append(" 命令菜单 ──")
        // 顶层 flag 汇总：声明在当前 [node] 自身上的 flags（非递归收集子树）。
        // 子节点专属 flag 仍在该子节点行尾展示（下方循环），父节点的 flag 在这里集中亮相。
        val ownFlags = FlagRegistry.flagsOf(node)
        if (ownFlags.isNotEmpty()) {
            sb.append('\n').append("  flags: ")
            sb.append(ownFlags.sortedBy { it.name }.joinToString(", ") { f ->
                buildString {
                    append('-').append(f.name)
                    if (f.hasValue) append(" <").append(f.description.ifEmpty { f.name }).append('>')
                }
            })
        }
        for ((index, child) in children.withIndex()) {
            val isLast = index == children.size - 1
            val prefix = if (isLast) "╰─ " else "├─ "
            sb.append('\n').append(prefix)
            // 节点标签
            val childLabel = if (child is LiteralCommandNode<*>) child.name else "<${child.name}>"
            sb.append(childLabel)
            // 别名合并
            val aliasText = findAliasesForChild(registryPath, child)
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
            val path = "$registryPath/${child.name}"
            val desc = CommandDescriptionRegistry.get(path)
            if (desc != null) sb.append(" — ").append(desc)
            // Flag 展示
            val childFlags = FlagRegistry.flagsOf(child)
            if (childFlags.isNotEmpty()) {
                for (f in childFlags) {
                    sb.append(" [-").append(f.name)
                    if (f.hasValue) sb.append(" <").append(f.description.ifEmpty { f.name }).append('>')
                    sb.append(']')
                }
            }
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

    /**
     * 从 dispatcher.root 摘除指定名字的子节点。
     *
     * Brigadier `CommandNode` 没有公开 remove 接口，需要反射访问其内部的三个 Map：
     * `children`（按 name 索引所有子节点）、`literals`（仅 literal 节点）、`arguments`（仅 argument 节点）。
     * 三者都需要清理，否则可能在节点重新注册或子树查询时出现幽灵引用。
     *
     * 注意: Brigadier 升级时这些字段名可能变化；如果反射失败说明 brigadier 版本不兼容。
     * 调用方必须持有 [mutationLock]。
     */
    private fun removeChild(name: String) {
        val nodeClass = dispatcher.root.javaClass.superclass
        for (fieldName in arrayOf("children", "literals", "arguments")) {
            val field = nodeClass.getDeclaredField(fieldName)
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            (field.get(dispatcher.root) as MutableMap<String, *>).remove(name)
        }
    }

    /**
     * 从 payload 任意位置提取已声明的 flag 参数。
     *
     * Flag 可出现在 payload 的开头、中间、末尾，以及多个混排：
     * - 带值: `-name value` → 消费两个 token
     * - Boolean: `-name` → 消费一个 token，标 true
     *
     * **仅识别已声明的 flag**：未声明的 `-X` 视为普通 token 保留，避免误吞用户文字
     * 中的负号（如 `/draw 一只 -5 岁的猫`）。
     *
     * 算法：把 payload 按空格切 token，顺序扫描。命中已声明 flag 即消费，剩余 token
     * 用单个空格重拼为 cleanPayload 交给 brigadier。trim 前导/尾部多余空白。
     *
     * 副作用：连续多空白会被压缩为单空格——对 brigadier 解析无影响（它本就按空格切）；
     * 对 [top.zoyn.xkbot.api.command.dsl.greedyString] / [top.zoyn.xkbot.api.command.dsl.messageRest]
     * 等贪婪参数也无影响（它们抓的是"所有剩余 token"，不依赖原始空白数量）。
     *
     * 返回 (清理后的 payload, 提取到的 flags map)。
     */
    private fun extractFlags(
        payload: String,
        declared: Collection<FlagDef>,
    ): Pair<String, Map<String, String>> {
        if (declared.isEmpty()) return payload to emptyMap()
        // 用 map 加速「这个 token 是不是已声明 flag」查找
        val declaredByName: Map<String, FlagDef> = declared.associateBy { it.name }

        val tokens = payload.split(' ').filter { it.isNotEmpty() }
        val flags = mutableMapOf<String, String>()
        val remaining = mutableListOf<String>()

        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            if (tok.startsWith('-') && tok.length > 1) {
                val def = declaredByName[tok.substring(1)]
                if (def != null && def.name !in flags) {
                    if (def.hasValue) {
                        // 取下一个 token 作为 value；缺失则跳过当前 flag（保留为普通 token）
                        // 边界：`-name` 是末尾 token 且应为带值 flag → 用户笔误，作为普通 token 保留
                        val value = tokens.getOrNull(i + 1)
                        if (value != null && !looksLikeFlag(value, declaredByName)) {
                            flags[def.name] = value
                            i += 2
                            continue
                        }
                        // 没值或值看起来是另一个 flag → 这条 -name 当普通 token
                        remaining += tok
                        i++
                        continue
                    } else {
                        flags[def.name] = "true"
                        i++
                        continue
                    }
                }
            }
            // 未声明的 -X、普通 token、或 flag 名为空（孤零零的 -）→ 保留
            remaining += tok
            i++
        }

        return remaining.joinToString(" ") to flags
    }

    /**
     * value 位看起来像不像另一个已声明的 flag？避免 `-a -b 123` 把 `-b` 当成 a 的值。
     * 仅当 value 是 `-<已声明flag名>` 时才认作 flag，普通负数（`-5`）作为 value 接受。
     */
    private fun looksLikeFlag(token: String, declaredByName: Map<String, FlagDef>): Boolean {
        if (!token.startsWith('-') || token.length <= 1) return false
        return declaredByName.containsKey(token.substring(1))
    }
}
