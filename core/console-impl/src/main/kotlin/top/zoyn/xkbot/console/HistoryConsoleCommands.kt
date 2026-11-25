package top.zoyn.xkbot.console

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.runBlocking
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.history.ConversationKey
import top.zoyn.xkbot.api.history.ConversationType

/**
 * `/history`：聊天记录服务管理命令。
 *
 * 作用域解析：
 * - 群内执行（[GroupMessageEvent] 来源）→ 自动使用当前 `platform + botId + groupId`
 * - 控制台执行 → 必须显式给出 `平台 BotID 群ID`，不靠裸群号猜机器人
 *
 * 采集开关是"全局开启 + 会话手动启用"两级，本命令只操作会话级。
 */
public object HistoryConsoleCommands {

    /**
     * @param statusText 状态摘要；参数是解析出的会话（群内执行自动取当前群，控制台无参数时为 null）
     * @param setEnabled 开关某个会话，返回给用户看的消息
     * @param enableAll 批量开启"机器人已知的会话"，返回消息（仅控制台可用）
     */
    public fun history(
        statusText: suspend (ConversationKey?) -> String,
        setEnabled: suspend (ConversationKey, Boolean) -> String,
        enableAll: suspend () -> String,
    ): LiteralCommandNode<CommandSource> {
        CommandDescriptionRegistry.register("history", "聊天记录服务管理（状态 / 开启 / 关闭采集）")
        CommandDescriptionRegistry.register("history status", "查看采集状态与队列计数")
        CommandDescriptionRegistry.register("history enable", "开启某会话的采集；群内执行时作用于当前群")
        CommandDescriptionRegistry.register("history enable all", "批量开启已知会话（仅控制台）")
        CommandDescriptionRegistry.register("history disable", "关闭某会话的采集（保留已存历史）")

        fun reply(ctx: CommandContext<CommandSource>, text: String) {
            runBlocking { ctx.source.reply(text) }
        }

        fun action(ctx: CommandContext<CommandSource>, body: suspend (ConversationKey) -> String): Int {
            val key = scopeOf(
                ctx.source,
                ctx.stringOrNull("platform"),
                ctx.stringOrNull("bot"),
                ctx.stringOrNull("group"),
            )
            if (key == null) {
                reply(ctx, USAGE)
                return Command.SINGLE_SUCCESS
            }
            reply(ctx, runBlocking { body(key) })
            return Command.SINGLE_SUCCESS
        }

        val statusNode = LiteralArgumentBuilder.literal<CommandSource>("status")
            .executes { ctx ->
                // 群内执行时自动带上当前群，控制台无参数则只看全局
                val key = scopeOf(ctx.source, null, null, null)
                reply(ctx, runBlocking { statusText(key) })
                Command.SINGLE_SUCCESS
            }
            .then(
                scopeArguments { ctx ->
                    val key = scopeOf(ctx.source, ctx.stringOrNull("platform"), ctx.stringOrNull("bot"), ctx.stringOrNull("group"))
                    reply(ctx, runBlocking { statusText(key) })
                    if (key == null) reply(ctx, USAGE)
                    Command.SINGLE_SUCCESS
                },
            )

        val enableNode = LiteralArgumentBuilder.literal<CommandSource>("enable")
            .executes { ctx -> action(ctx) { key -> setEnabled(key, true) } }
            .then(
                LiteralArgumentBuilder.literal<CommandSource>("all")
                    .requires { src -> src is ConsoleCommandSource }
                    .executes { ctx ->
                        reply(ctx, runBlocking { enableAll() })
                        Command.SINGLE_SUCCESS
                    },
            )
            .then(scopeArguments { ctx -> action(ctx) { key -> setEnabled(key, true) } })

        val disableNode = LiteralArgumentBuilder.literal<CommandSource>("disable")
            .executes { ctx -> action(ctx) { key -> setEnabled(key, false) } }
            .then(scopeArguments { ctx -> action(ctx) { key -> setEnabled(key, false) } })

        return LiteralArgumentBuilder.literal<CommandSource>("history")
            .requires { src -> runBlocking { src.hasPermission("xkbot.history") } }
            .then(statusNode)
            .then(enableNode)
            .then(disableNode)
            .build()
    }

    /** `platform botId groupId` 三段可选参数。 */
    private fun scopeArguments(
        run: (CommandContext<CommandSource>) -> Int,
    ): RequiredArgumentBuilder<CommandSource, String> =
        RequiredArgumentBuilder.argument<CommandSource, String>("platform", StringArgumentType.word())
            .then(
                RequiredArgumentBuilder.argument<CommandSource, String>("bot", StringArgumentType.word())
                    .then(
                        RequiredArgumentBuilder.argument<CommandSource, String>("group", StringArgumentType.word())
                            .executes { ctx -> run(ctx) },
                    ),
            )

    private fun CommandContext<CommandSource>.stringOrNull(name: String): String? =
        runCatching { StringArgumentType.getString(this, name) }.getOrNull()

    private fun scopeOf(
        source: CommandSource,
        platform: String?,
        bot: String?,
        group: String?,
    ): ConversationKey? {
        if (source is MessageCommandSource) {
            val event = source.event
            if (event is GroupMessageEvent) {
                return ConversationKey(
                    platform = event.bot.platform,
                    botId = event.bot.id,
                    type = ConversationType.GROUP,
                    conversationId = event.groupId.toString(),
                )
            }
        }
        if (platform.isNullOrBlank() || bot.isNullOrBlank() || group.isNullOrBlank()) return null
        val botId = bot.toLongOrNull() ?: return null
        return ConversationKey(platform, botId, ConversationType.GROUP, group)
    }

    private const val USAGE: String =
        "用法：/history status|enable|disable [平台 BotID 群ID]；群里直接执行时作用于当前群；" +
            "控制台需显式给出，例如 /history enable qq-official 102129515 2000000000000"
}
