package top.zoyn.xkbot.samples.echo

import top.zoyn.xkbot.api.command.cooldown.CooldownKey
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import kotlin.time.Duration.Companion.seconds

/**
 * 示例插件：演示命令、事件订阅、冷却。
 *
 * 注意：本批次（批 A）仅迁移生命周期与资源回收形态：
 * - 已不再 override `onLoad(context)`；改为 `onEnable()`。
 * - 已不再维护 `closeables`；命令、事件订阅由 [XkBotPlugin] 基类自动登记。
 * 冷却仍是批 A 之前的旧形态（`cooldown(name){}` 工厂 + `executes(cooldown=...)` 旁路）；
 * 节点级 `cooldown {}` DSL、`user/group/global/bot` 作用域原语将在批 B 引入。
 */
public class EchoPlugin : XkBotPlugin() {

    override suspend fun onEnable() {
        logger.info("echo-plugin 加载完成 dataDir={}", dataDir)

        // 给 /ping 挂 1 秒冷却（按命令源 subject 散开），命中冷却时给出剩余毫秒提示
        val pingCooldown = cooldown("echo.ping") {
            window = 1.seconds
            capacity = 1
            key { src -> CooldownKey.subject(src.subject) }
            onCooling { src, remain -> src.reply("再等 $remain ms 再 /ping 一次") }
        }

        commands("ping") {
            requires { hasPermission("samples.echo.ping") }
            executes(cooldown = pingCooldown) { src ->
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
