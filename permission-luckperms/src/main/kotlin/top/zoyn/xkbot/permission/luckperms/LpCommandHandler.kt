package top.zoyn.xkbot.permission.luckperms

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.permission.PermissionService
import java.util.UUID

/**
 * 把 LP 自家命令系统挂到 framework Brigadier dispatcher。
 *
 * 用户在 QQ 群聊 / 控制台发 `/lp user X permission set foo true`，命令路径: 
 * 1. framework `MessageDispatcher` / `ConsoleCommandReader` 解析 `/lp` 字面量
 * 2. brigadier `executes` 拿到 greedy string `"user X permission set foo true"`
 * 3. 本类 [route] 反射构造 LP `Sender` + 反射调 LP `CommandManager.executeCommand`
 * 4. LP 命令体内同步调 `Sender.sendMessage(Component)` → replySink 累积
 * 5. join 后一次性 `source.reply(buffer)` 发回原源
 *
 * **跨 ClassLoader 边界**: 所有 LP 类型由 lp-CL 加载，framework-CL 通过反射调用
 * [LuckPermsRuntime.pluginAny] 上的 `wrapAsSender` / `routeCommand` facade，参数全部是
 * 跨 CL 共享值类型（UUID / String / Boolean / Function1 / List<String>）。
 *
 * **生命周期**: [LuckPermsPermissionProvider.start] 成功 attach LP 后，
 * 由 [BootstrapMain][top.zoyn.xkbot.app.BootstrapMain] 调用 [registerOn]；返回的
 * [AutoCloseable] 在 framework shutdown 时关闭即可。
 */
public class LpCommandHandler internal constructor(
    private val runtime: LuckPermsRuntime,
    private val mapper: LuckPermsSubjectMapper,
    private val permissionService: PermissionService,
) {

    private val logger = LoggerFactory.getLogger(LpCommandHandler::class.java)

    /**
     * 反射缓存: 避免每次命令调用都 getMethod。
     * [LuckPermsPermissionProvider.start] 已经在自家路径缓存过 wrapAsSender / setNode 等，
     * 这里独立缓存 `routeCommand`。
     */
    private val routeCommandMethod: java.lang.reflect.Method =
        runtime.pluginAny.javaClass.getMethod("routeCommand", Any::class.java, String::class.java, List::class.java)

    private val wrapAsSenderMethod: java.lang.reflect.Method =
        runtime.pluginAny.javaClass.getMethod(
            "wrapAsSender",
            UUID::class.java,
            String::class.java,
            java.lang.Boolean.TYPE,
            Function1::class.java,
            Function1::class.java,
        )

    /**
     * 注册 `/lp` 顶层命令到 [commandRegistry]。返回的 [AutoCloseable] 关闭时解绑命令。
     */
    public fun registerOn(commandRegistry: CommandRegistry): AutoCloseable {
        top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry.register("lp", "LuckPerms 权限管理")
        val rest = RequiredArgumentBuilder.argument<CommandSource, String>("rest", StringArgumentType.greedyString())
            .executes { ctx ->
                val source = ctx.source
                val tail = resolvePlaceholders(StringArgumentType.getString(ctx, "rest"), source)
                runBlocking { route(source, tail) }
                Command.SINGLE_SUCCESS
            }
        val lp = LiteralArgumentBuilder.literal<CommandSource>("lp")
            .requires { src -> runBlocking { src.hasPermission("xkbot.lp") } }
            .executes { ctx ->
                runBlocking { route(ctx.source, "") }
                Command.SINGLE_SUCCESS
            }
            .then(rest)
        return commandRegistry.register(lp.build())
    }

    /**
     * 走完一次 `/lp <rest>` 命令的转发: tokenize → wrap sender → executeCommand → 一次性回复。
     *
     * 输出累积策略: LP 命令体内可能多次 `sendMessage`（banner / 表头 / 每行数据 / 提示），
     * 本方法用 [StringBuilder] 累积，待 LP `executeCommand` 阻塞 join 完成后一次性 `source.reply`，
     * 避免在群聊场景刷屏。空输出（如静默成功）则不发送。
     */
    internal suspend fun route(source: CommandSource, rest: String) {
        val args = tokenize(rest)
        val isConsole = source is ConsoleCommandSource

        // 控制台: replySink 立即逐行输出（支持 LP verbose 等异步推送）
        // 群聊/私聊: 累积后一次性 reply（避免刷屏）
        val replyBuffer = if (isConsole) null else StringBuilder()
        val replySink: (String) -> Unit = { line ->
            if (isConsole) {
                val rendered = LegacyColorTranslator.translateToAnsi(line)
                kotlinx.coroutines.runBlocking { source.reply(rendered) }
            } else {
                if (replyBuffer!!.isNotEmpty()) replyBuffer.append('\n')
                replyBuffer.append(line)
            }
        }

        // LP `Sender.hasPermission(node)` 反向桥到 framework PermissionService。
        // 使用 source.defaultContext 自动带上 bot/channel/qq-group。
        val permissionCheckSink: (String) -> String = { node ->
            val granted = runBlocking {
                permissionService.hasPermission(source.subject, node, source.defaultContext)
            }
            if (granted) "TRUE" else "UNDEFINED"
        }

        val uuid = mapper.uuidOf(source.subject)
        val name = displayNameOf(source)

        // 反射构造 LP Sender + 调 routeCommand；切到 IO 线程避免阻塞 brigadier 调度协程
        try {
            withContext(Dispatchers.IO) {
                runtime.runOnIsolatedClassLoader {
                    val senderAny = wrapAsSenderMethod.invoke(
                        runtime.pluginAny,
                        uuid,
                        name,
                        isConsole,
                        replySink,
                        permissionCheckSink,
                    ) ?: error("wrapAsSender returned null")
                    routeCommandMethod.invoke(runtime.pluginAny, senderAny, "lp", args)
                }
            }
        } catch (t: Throwable) {
            val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            logger.warn("LP /lp 命令执行异常 args={} err={}", args, cause.message, cause)
            source.reply("命令执行出错: ${cause.message ?: cause.javaClass.simpleName}")
            return
        }

        // 控制台已即时输出，不需要再 reply；群聊/私聊走 buffer 一次性发送
        if (!isConsole) {
            val output = replyBuffer!!.toString()
            if (output.isNotBlank()) {
                source.reply(LegacyColorTranslator.stripLegacyColor(output))
            }
        }
    }

    private fun displayNameOf(source: CommandSource): String = when (source) {
        is ConsoleCommandSource -> "Console"
        is MessageCommandSource -> source.sender.nickname ?: "QQ-User-${source.sender.qq}"
    }

    /**
     * 简单 tokenizer: 按空白分割，丢弃空 token；不处理引号。
     *
     * LP 自家 `ArgumentTokenizer.EXECUTE` 支持引号包裹含空格的参数，但那个类在 lp-CL，
     * framework-CL 直接调用要再加一层反射。当前 `/lp` 命令日常使用基本不会写带引号的参数
     * （QQ 用户场景更不会），简单实现已够用。后续如有需要再升级。
     */
    private fun tokenize(rest: String): List<String> {
        val trimmed = rest.trim()
        if (trimmed.isEmpty()) return emptyList()
        return trimmed.split(WHITESPACE).filter { it.isNotEmpty() }
    }

    /**
     * 把 rest 字符串中的占位符（`\u0000<idx>\u0000`）替换为真实值。
     *
     * At 段 → QQ 号字符串（LP 用 QQ 号作为用户标识）。
     * 其他段 → 移除（LP 不认识图片/回复等段）。
     */
    private fun resolvePlaceholders(text: String, source: CommandSource): String {
        val refs = source.segmentRefs
        if (refs.isEmpty()) return text
        val pattern = top.zoyn.xkbot.api.command.dsl.MessagePayloadEncoding.PLACEHOLDER_PATTERN
        return pattern.replace(text) { match ->
            val idx = match.groupValues[1].toIntOrNull() ?: return@replace ""
            val seg = refs.getOrNull(idx) ?: return@replace ""
            when (seg) {
                is top.zoyn.xkbot.api.message.MessageSegment.At -> seg.qq.toString()
                else -> ""
            }
        }
    }

    private companion object {
        private val WHITESPACE = Regex("\\s+")
    }
}
