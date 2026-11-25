package top.zoyn.xkbot.samples.echo

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.context.CommandContext
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.config.Config
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import kotlin.time.Duration.Companion.seconds

/**
 * 示例插件: 演示框架全部核心 API。
 *
 * 覆盖能力: 
 * - 命令注册（`/ping`、`/echo`、`/echo say <msg>`、`/echo count`、`/echo reload`）
 * - 节点级冷却（`/ping` 每用户 1s）
 * - 权限检查（`samples.echo.ping`、`samples.echo.say`、`samples.echo.admin`）
 * - 配置注入（`@Config` + data class，首次启动自动生成 `plugins/echo/config.conf`）
 * - KV 存储（持久化 /ping 调用次数）
 * - 定时任务（心跳日志）
 * - 事件订阅（群聊关键词触发）
 * - 跨插件服务注册（`EchoService`）
 *
 * 资源回收完全交给框架: 通过 [XkBotPlugin] 基类的 helper 注册的资源会在 disable 时自动注销。
 */
public class EchoPlugin : XkBotPlugin() {

    /** 框架在 onLoad 前自动注入；文件不存在时写默认值到 plugins/echo/config.conf。 */
    @Config
    public lateinit var config: EchoConfig

    private val kvKeyPingCount = "echo:ping-count"

    /** Web 页面用的内存统计（每小时 /ping 次数、最近回显）。 */
    private val webStats = EchoWebStats()

    override suspend fun onEnable() {
        logger.info("echo-plugin 加载完成 dataDir={}", dataDir)

        // ---- Web 控制台页面 / 小组件 / 数据源 / 动作（见 EchoWebUi.kt）----
        registerWebUi(webStats)

        // ---- 跨插件服务注册 ----
        registerService<EchoService>(object : EchoService {
            override fun getGreeting(): String = config.greeting
            override suspend fun getPingCount(): Long = readPingCount()
        })

        // ---- 命令: /ping（带冷却 + 权限 + KV 计数 + 别名 /p） ----
        commands("ping", aliases = listOf("p")) {
            description("测试延迟")
            requires { hasPermission("samples.echo.ping") }
            cooldown {
                user(1.seconds)
                onCooling { source, _, remain ->
                    source.reply("再等 ${remain} ms 再 /ping")
                }
            }
            executes { src ->
                incrementPingCount()
                webStats.recordPing()
                context.web.publish("updated")
                src.reply("pong")
                SINGLE_SUCCESS
            }
        }

        // ---- 命令: /echo（子命令树） ----
        commands("echo") {
            description("示例插件命令")
            // /echo — 显示插件信息
            executes { src ->
                src.reply("Echo Sample Plugin v${description.version} | greeting=${config.greeting}")
                SINGLE_SUCCESS
            }

            // /echo say <message> — 回显消息
            literal("say") {
                requires { hasPermission("samples.echo.say") }
                argument("message", StringArgumentType.greedyString()) {
                    executes { ctx: CommandContext<CommandSource> ->
                        val msg = StringArgumentType.getString(ctx, "message")
                        val messageSource = ctx.source as? MessageCommandSource
                        val sender = messageSource?.sender
                            ?.let { "${it.nickname ?: ""}(${it.qq})" } ?: "控制台"
                        val scope = when (messageSource?.event) {
                            is GroupMessageEvent -> "group"
                            null -> "console"
                            else -> "private"
                        }
                        webStats.recordSay(sender, msg, scope)
                        context.web.publish("recent-updated")
                        ctx.source.reply("${config.sayPrefix}$msg")
                        SINGLE_SUCCESS
                    }
                }
            }

            // /echo count — 显示 /ping 累计次数
            literal("count") {
                executes { src ->
                    val count = readPingCount()
                    src.reply("/ping 累计调用次数: $count")
                    SINGLE_SUCCESS
                }
            }

            // /echo reload — 手动触发配置重载提示
            literal("reload") {
                requires { hasPermission("samples.echo.admin") }
                executes { src ->
                    // 配置热重载由框架 ConfigWatchService 自动处理（文件修改时触发），
                    // 这里只是演示"手动读取当前值"的用法。
                    src.reply("当前配置: greeting=${config.greeting}, heartbeat=${config.heartbeatIntervalSeconds}s, sayPrefix=${config.sayPrefix}")
                    SINGLE_SUCCESS
                }
            }
        }

        // ---- 事件订阅: 群聊关键词触发 ----
        on<GroupMessageEvent> { event ->
            if ("你好小K" in event.message.contentToString()) {
                event.reply(config.greeting)
            }
        }

        // ---- 定时任务: 心跳日志 ----
        if (config.heartbeatIntervalSeconds > 0) {
            val interval = config.heartbeatIntervalSeconds.seconds
            context.scheduler.repeat(interval, interval) {
                val count = readPingCount()
                logger.info("heartbeat: ping-count={}, greeting={}", count, config.greeting)
            }
        }
    }

    // ---- KV 存储辅助 ----

    private suspend fun readPingCount(): Long {
        val bytes = context.storage.kv().get(kvKeyPingCount) ?: return 0L
        return String(bytes).toLongOrNull() ?: 0L
    }

    private suspend fun incrementPingCount() {
        val current = readPingCount()
        context.storage.kv().put(kvKeyPingCount, (current + 1).toString().toByteArray())
    }
}
