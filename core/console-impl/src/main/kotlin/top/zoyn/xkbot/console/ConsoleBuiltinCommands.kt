package top.zoyn.xkbot.console

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.runBlocking
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry
import top.zoyn.xkbot.api.plugin.PluginDescription
import java.util.concurrent.CompletableFuture

/**
 * 控制台内置命令。每个函数返回一个 [LiteralCommandNode]，由 BootstrapMain 注册到全局 dispatcher。
 */
public object ConsoleBuiltinCommands {

    /**
     * `plugin` 命令树: 插件热加载管理。
     *
     * 子命令: 
     * - `/plugin list` — 列出已加载插件
     * - `/plugin load <id>` — 加载新插件
     * - `/plugin unload <id>` — 卸载插件
     * - `/plugin reload <id>` — 重载插件
     *
     * @param descriptionsProvider 获取当前已加载插件列表
     * @param onLoad 加载指定 id 的插件，返回人类可读的结果消息
     * @param onUnload 卸载指定 id 的插件，返回人类可读的结果消息
     * @param onReload 重载指定 id 的插件，返回人类可读的结果消息
     */
    public fun plugin(
        descriptionsProvider: () -> List<PluginDescription>,
        onLoad: suspend (id: String) -> String,
        onUnload: suspend (id: String) -> String,
        onReload: suspend (id: String) -> String,
    ): LiteralCommandNode<CommandSource> {
        // 注册子命令描述（供命令菜单展示）
        CommandDescriptionRegistry.register("plugin", "插件管理")
        CommandDescriptionRegistry.register("plugin/list", "列出已加载插件")
        CommandDescriptionRegistry.register("plugin/load", "加载新插件")
        CommandDescriptionRegistry.register("plugin/unload", "卸载插件")
        CommandDescriptionRegistry.register("plugin/reload", "重载插件")

        // 建议已加载的插件 id（用于 unload / reload）
        val loadedIdSuggestions = { _: CommandContext<CommandSource>, builder: SuggestionsBuilder ->
            descriptionsProvider().forEach { builder.suggest(it.id) }
            builder.buildFuture()
        }

        return LiteralArgumentBuilder.literal<CommandSource>("plugin")
            .requires { src -> runBlocking { src.hasPermission("xkbot.plugin") } }
            // /plugin list
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("list")
                    .executes { ctx ->
                        val list = descriptionsProvider()
                        val text = if (list.isEmpty()) {
                            "插件列表 (0): 无"
                        } else {
                            val plugins = list.joinToString(", ") { d ->
                                val authors = if (d.authors.isEmpty()) "" else " by ${d.authors.joinToString(", ")}"
                                "${d.name} v${d.version}$authors"
                            }
                            "插件列表 (${list.size}): $plugins"
                        }
                        runBlocking { ctx.source.reply(text) }
                        Command.SINGLE_SUCCESS
                    }
            )
            // /plugin load <id>
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("load")
                    .then(
                        com.mojang.brigadier.builder.RequiredArgumentBuilder
                            .argument<CommandSource, String>("id", StringArgumentType.word())
                            .executes { ctx: CommandContext<CommandSource> ->
                                val id = StringArgumentType.getString(ctx, "id")
                                val result = runBlocking { onLoad(id) }
                                runBlocking { ctx.source.reply(result) }
                                Command.SINGLE_SUCCESS
                            }
                    )
            )
            // /plugin unload <id>
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("unload")
                    .then(
                        com.mojang.brigadier.builder.RequiredArgumentBuilder
                            .argument<CommandSource, String>("id", StringArgumentType.word())
                            .suggests(loadedIdSuggestions)
                            .executes { ctx: CommandContext<CommandSource> ->
                                val id = StringArgumentType.getString(ctx, "id")
                                val result = runBlocking { onUnload(id) }
                                runBlocking { ctx.source.reply(result) }
                                Command.SINGLE_SUCCESS
                            }
                    )
            )
            // /plugin reload <id>
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("reload")
                    .then(
                        com.mojang.brigadier.builder.RequiredArgumentBuilder
                            .argument<CommandSource, String>("id", StringArgumentType.word())
                            .suggests(loadedIdSuggestions)
                            .executes { ctx: CommandContext<CommandSource> ->
                                val id = StringArgumentType.getString(ctx, "id")
                                val result = runBlocking { onReload(id) }
                                runBlocking { ctx.source.reply(result) }
                                Command.SINGLE_SUCCESS
                            }
                    )
            )
            .build()
    }

    /**
     * `status` 命令: 显示框架运行状态。
     *
     * @param statusProvider 返回格式化好的状态文本
     */
    public fun status(
        statusProvider: () -> String,
    ): LiteralCommandNode<CommandSource> {
        CommandDescriptionRegistry.register("status", "查看运行状态")
        return LiteralArgumentBuilder.literal<CommandSource>("status")
            .executes { ctx ->
                val text = statusProvider()
                runBlocking { ctx.source.reply(text) }
                Command.SINGLE_SUCCESS
            }
            .build()
    }

    /**
     * `perms` 命令树: 权限节点查询。
     *
     * 子命令: 
     * - `/perms list` — 列出所有已注册的权限节点
     * - `/perms check <user> <node>` — 检查指定用户是否拥有某权限
     */
    public fun perms(        allPermissions: () -> List<top.zoyn.xkbot.api.permission.PermissionDeclaration>,
        checkPermission: suspend (userId: Long, node: String) -> Boolean,
    ): LiteralCommandNode<CommandSource> {
        CommandDescriptionRegistry.register("perms", "权限节点查询")
        CommandDescriptionRegistry.register("perms/list", "列出所有权限节点")
        CommandDescriptionRegistry.register("perms/check", "检查用户权限")

        return LiteralArgumentBuilder.literal<CommandSource>("perms")
            .requires { src -> runBlocking { src.hasPermission("xkbot.perms") } }
            // /perms list
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("list")
                    .executes { ctx ->
                        val perms = allPermissions()
                        val text = if (perms.isEmpty()) {
                            "（无已注册权限节点）"
                        } else {
                            "已注册权限节点 (${perms.size}):\n" + perms.joinToString("\n") { p ->
                                val default = if (p.defaultValue) "默认允许" else "默认拒绝"
                                "  ${p.node} - ${p.description.ifEmpty { "无描述" }} [$default]"
                            }
                        }
                        runBlocking { ctx.source.reply(text) }
                        Command.SINGLE_SUCCESS
                    }
            )
            // /perms check <user> <node>
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("check")
                    .then(
                        com.mojang.brigadier.builder.RequiredArgumentBuilder
                            .argument<CommandSource, String>("user", StringArgumentType.word())
                            .then(
                                com.mojang.brigadier.builder.RequiredArgumentBuilder
                                    .argument<CommandSource, String>("node", StringArgumentType.word())
                                    .executes { ctx ->
                                        val userStr = StringArgumentType.getString(ctx, "user")
                                        val node = StringArgumentType.getString(ctx, "node")
                                        val userId = userStr.toLongOrNull()
                                        if (userId == null) {
                                            runBlocking { ctx.source.reply("用户 ID 必须是数字（QQ 号）") }
                                            return@executes Command.SINGLE_SUCCESS
                                        }
                                        val has = runBlocking { checkPermission(userId, node) }
                                        val result = if (has) "✓ 拥有" else "✗ 没有"
                                        runBlocking { ctx.source.reply("用户 $userId 权限 $node: $result") }
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
            )
            .build()
    }

    /**
     * `web` 命令树: Web 控制台 IP 白名单管理与账号重置。
     *
     * 子命令: 
     * - `/web list` — 列出当前白名单（静态 + 动态）
     * - `/web allow <ip>` — 添加 IP / CIDR 到动态白名单
     * - `/web remove <ip>` — 从动态白名单移除
     * - `/web reset [confirm]` — 删除全部 Web 账号并回到首次初始化（需 `confirm` 才执行）
     *
     * **来源限制**: 仅允许控制台（`channel=console`）与私聊（`channel=private`）触发；
     * 群聊里执行直接拒绝——白名单和账号重置是访问控制，不应在群里公开操作。
     *
     * **权限**: `xkbot.web.admin`。控制台 `hasPermission` 永真天然拥有；私聊需显式授权。
     *
     * 各操作通过 lambda 注入（返回人类可读结果），避免 console-impl 依赖 web-console。
     *
     * @param addAction (ip, addedBy) → 结果消息
     * @param removeAction (ip) → 结果消息
     * @param listAction () → 结果消息
     * @param resetAction 为 null 时不注册 `/web reset`；(confirm) → 结果消息
     */
    public fun web(
        addAction: suspend (ip: String, addedBy: String?) -> String,
        removeAction: suspend (ip: String) -> String,
        listAction: suspend () -> String,
        resetAction: (suspend (confirm: Boolean) -> String)? = null,
    ): LiteralCommandNode<CommandSource> {
        CommandDescriptionRegistry.register("web", "Web 控制台 IP 白名单管理")
        CommandDescriptionRegistry.register("web/list", "列出 IP 白名单")
        CommandDescriptionRegistry.register("web/allow", "添加 IP 到白名单")
        CommandDescriptionRegistry.register("web/remove", "从白名单移除 IP")
        CommandDescriptionRegistry.register("web/reset", "重置 Web 账号（回到首次初始化）")
        CommandDescriptionRegistry.register("web/reset confirm", "确认重置 Web 账号")

        // 群聊拒绝：channel 为 group 时不放行。返回 null 表示允许，非 null 是拒绝原因。
        fun rejectIfGroup(source: CommandSource): String? {
            val channel = source.defaultContext.toMap()["channel"]
            return if (channel == "group") "该命令不能在群聊中使用，请用私聊或服务器控制台。" else null
        }

        // 操作者标识：控制台用 "console"，其它用 subject.userId
        fun actorOf(source: CommandSource): String {
            val channel = source.defaultContext.toMap()["channel"]
            return if (channel == "console") "console" else source.subject.userId.toString()
        }

        return LiteralArgumentBuilder.literal<CommandSource>("web")
            .requires { src -> runBlocking { src.hasPermission("xkbot.web.admin") } }
            // /web list
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("list")
                    .executes { ctx ->
                        rejectIfGroup(ctx.source)?.let { reason ->
                            runBlocking { ctx.source.reply(reason) }
                            return@executes Command.SINGLE_SUCCESS
                        }
                        val text = runBlocking { listAction() }
                        runBlocking { ctx.source.reply(text) }
                        Command.SINGLE_SUCCESS
                    }
            )
            // /web allow <ip>
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("allow")
                    .then(
                        com.mojang.brigadier.builder.RequiredArgumentBuilder
                            .argument<CommandSource, String>("ip", StringArgumentType.string())
                            .executes { ctx: CommandContext<CommandSource> ->
                                rejectIfGroup(ctx.source)?.let { reason ->
                                    runBlocking { ctx.source.reply(reason) }
                                    return@executes Command.SINGLE_SUCCESS
                                }
                                val ip = StringArgumentType.getString(ctx, "ip")
                                val result = runBlocking { addAction(ip, actorOf(ctx.source)) }
                                runBlocking { ctx.source.reply(result) }
                                Command.SINGLE_SUCCESS
                            }
                    )
            )
            // /web remove <ip>
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("remove")
                    .then(
                        com.mojang.brigadier.builder.RequiredArgumentBuilder
                            .argument<CommandSource, String>("ip", StringArgumentType.string())
                            .executes { ctx: CommandContext<CommandSource> ->
                                rejectIfGroup(ctx.source)?.let { reason ->
                                    runBlocking { ctx.source.reply(reason) }
                                    return@executes Command.SINGLE_SUCCESS
                                }
                                val ip = StringArgumentType.getString(ctx, "ip")
                                val result = runBlocking { removeAction(ip) }
                                runBlocking { ctx.source.reply(result) }
                                Command.SINGLE_SUCCESS
                            }
                    )
            )
            // /web reset [confirm]
            .apply {
                resetAction?.let { reset ->
                    then(
                        LiteralArgumentBuilder.literal<CommandSource>("reset")
                            .executes { ctx ->
                                rejectIfGroup(ctx.source)?.let { reason ->
                                    runBlocking { ctx.source.reply(reason) }
                                    return@executes Command.SINGLE_SUCCESS
                                }
                                val text = runBlocking { reset(false) }
                                runBlocking { ctx.source.reply(text) }
                                Command.SINGLE_SUCCESS
                            }
                            .then(
                                LiteralArgumentBuilder.literal<CommandSource>("confirm")
                                    .executes { ctx ->
                                        rejectIfGroup(ctx.source)?.let { reason ->
                                            runBlocking { ctx.source.reply(reason) }
                                            return@executes Command.SINGLE_SUCCESS
                                        }
                                        val text = runBlocking { reset(true) }
                                        runBlocking { ctx.source.reply(text) }
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
                }
            }
            .build()
    }
}
