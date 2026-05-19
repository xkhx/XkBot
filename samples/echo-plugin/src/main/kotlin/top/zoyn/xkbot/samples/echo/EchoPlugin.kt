package top.zoyn.xkbot.samples.echo

import top.zoyn.xkbot.api.command.cooldown.CooldownKey
import top.zoyn.xkbot.api.command.cooldown.cooldown
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.command.dsl.commands
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.subscribe
import top.zoyn.xkbot.api.plugin.PluginContext
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import kotlin.time.Duration.Companion.seconds

/**
 * 示例插件：演示命令、事件订阅、冷却。
 */
public class EchoPlugin : XkBotPlugin {

    private val closeables = mutableListOf<AutoCloseable>()

    override suspend fun onLoad(context: PluginContext) {
        context.logger.info("echo-plugin 加载完成 dataDir={}", context.dataDirectory)

        // 给 /ping 挂 1 秒冷却（按命令源 subject 散开），命中冷却时给出剩余毫秒提示
        val pingCooldown = cooldown("echo.ping") {
            window = 1.seconds
            capacity = 1
            key { src -> CooldownKey.subject(src.subject) }
            onCooling { src, remain -> src.reply("再等 $remain ms 再 /ping 一次") }
        }

        // 注册 /ping 命令
        val node = commands("ping") {
            requires { hasPermission("samples.echo.ping") }
            executes(cooldown = pingCooldown) { src ->
                src.reply("pong")
                SINGLE_SUCCESS
            }
        }
        closeables += context.commands.register(node)

        // 群消息中包含「你好小K」时回复
        val reg = context.eventBus.subscribe<GroupMessageEvent> { event ->
            if ("你好小K" in event.message.contentToString()) {
                event.reply("你好，我是 XkBot 示例插件。")
            }
        }
        closeables += AutoCloseable { reg.unregister() }
    }

    override suspend fun onDisable() {
        closeables.asReversed().forEach { runCatching { it.close() } }
        closeables.clear()
    }
}
