package top.zoyn.xkbot.samples.echo

import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import kotlin.time.Duration.Companion.seconds

/**
 * 示例插件：演示命令、节点级冷却、事件订阅。
 *
 * 资源回收完全交给框架：通过 [XkBotPlugin] 基类的 [commands] / [on] helper 注册的资源
 * 会在 disable 时自动注销，无需维护 closeables 列表。
 */
public class EchoPlugin : XkBotPlugin() {

    override suspend fun onEnable() {
        logger.info("echo-plugin 加载完成 dataDir={}", dataDir)

        commands("ping") {
            requires { hasPermission("samples.echo.ping") }
            cooldown {
                user(1.seconds)
                onCooling { source, _, remain ->
                    source.reply("再等 ${remain} ms 再 /ping")
                }
            }
            executes { src ->
                src.reply("pong")
                SINGLE_SUCCESS
            }
        }

        on<GroupMessageEvent> { event ->
            if ("你好小K" in event.message.contentToString()) {
                event.reply("你好，我是 XkBot 示例插件。")
            }
        }
    }
}
