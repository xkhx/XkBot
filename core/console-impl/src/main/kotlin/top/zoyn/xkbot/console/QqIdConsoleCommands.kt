package top.zoyn.xkbot.console

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.runBlocking
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry

/**
 * `/qqid`：QQ 官方 Bot 的 openid ↔ 数字 ID 查询命令。
 *
 * 老插件与权限系统都按数字 ID 工作，而官方只给字符串 openid，映射出的数字 ID 又不等于真实 QQ 号，
 * 因此需要一条命令把人看到的 openid/昵称和框架里的数字 ID 对上。
 *
 * **仅控制台可用**：服务器 stdin 与 Web 控制台命令框都属于控制台来源（`channel = console`），
 * QQ 群、私聊等消息来源会被拒绝。
 */
public object QqIdConsoleCommands {

    /**
     * 构造 `/qqid` 命令树。
     *
     * @param listBots 列出已配置的官方 Bot（名称 + AppID + 连接状态）
     * @param lookupUser 查询用户，(appId 或 null, 输入) → 结果文本
     * @param lookupGroup 查询群，(appId 或 null, 输入) → 结果文本
     */
    public fun qqid(
        listBots: suspend () -> String,
        lookupUser: suspend (appId: String?, input: String) -> String,
        lookupGroup: suspend (appId: String?, input: String) -> String,
    ): LiteralCommandNode<CommandSource> {
        CommandDescriptionRegistry.register("qqid", "查询 QQ 官方 Bot 的 openid 与数字 ID 映射（仅控制台）")
        CommandDescriptionRegistry.register("qqid bots", "列出已配置的 QQ 官方 Bot")
        CommandDescriptionRegistry.register("qqid user", "查询用户：/qqid user <数字ID|openid> [AppID]")
        CommandDescriptionRegistry.register("qqid group", "查询群：/qqid group <数字ID|openid> [AppID]")

        return LiteralArgumentBuilder.literal<CommandSource>("qqid")
            .requires { src ->
                // 非控制台来源直接拒绝（权限节点之外再加一道来源限制）
                val channel = src.defaultContext.toMap()["channel"]
                channel == "console" && runBlocking { src.hasPermission("xkbot.qqid") }
            }
            // /qqid bots
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("bots")
                    .executes { ctx ->
                        reply(ctx, runBlocking { listBots() })
                        Command.SINGLE_SUCCESS
                    }
            )
            // /qqid user <query> [AppID]
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("user")
                    .then(
                        RequiredArgumentBuilder.argument<CommandSource, String>("query", StringArgumentType.string())
                            .executes { ctx ->
                                val query = StringArgumentType.getString(ctx, "query")
                                reply(ctx, runBlocking { lookupUser(null, query) })
                                Command.SINGLE_SUCCESS
                            }
                            .then(
                                RequiredArgumentBuilder.argument<CommandSource, String>("appId", StringArgumentType.string())
                                    .executes { ctx ->
                                        val query = StringArgumentType.getString(ctx, "query")
                                        val appId = StringArgumentType.getString(ctx, "appId")
                                        reply(ctx, runBlocking { lookupUser(appId, query) })
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
            )
            // /qqid group <query> [AppID]
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("group")
                    .then(
                        RequiredArgumentBuilder.argument<CommandSource, String>("query", StringArgumentType.string())
                            .executes { ctx ->
                                val query = StringArgumentType.getString(ctx, "query")
                                reply(ctx, runBlocking { lookupGroup(null, query) })
                                Command.SINGLE_SUCCESS
                            }
                            .then(
                                RequiredArgumentBuilder.argument<CommandSource, String>("appId", StringArgumentType.string())
                                    .executes { ctx ->
                                        val query = StringArgumentType.getString(ctx, "query")
                                        val appId = StringArgumentType.getString(ctx, "appId")
                                        reply(ctx, runBlocking { lookupGroup(appId, query) })
                                        Command.SINGLE_SUCCESS
                                    }
                            )
                    )
            )
            .build()
    }

    private fun reply(ctx: CommandContext<CommandSource>, text: String) {
        runBlocking { ctx.source.reply(text) }
    }

    /** 供上层判断输入是数字 ID 还是 openid。 */
    public fun looksLikeMappedId(input: String): Boolean =
        input.isNotEmpty() && input.all { it.isDigit() } && input.length < 15

    /** 供上层解析可选的数字 ID。 */
    public fun parseMappedId(input: String): Long? = input.toLongOrNull()
}
