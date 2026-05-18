package top.zoyn.xkbot.command

import com.mojang.brigadier.exceptions.CommandSyntaxException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.command.dsl.commands
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject
import java.util.concurrent.atomic.AtomicInteger

/**
 * M6a 验收命门：DSL `requires { hasPermission(...) }` 通过 [CommandSource.hasPermission]
 * 调到 [PermissionService]，再走到 brigadier 的 predicate。
 *
 * 验证语义：
 * - service 返回 true：executes 块被调用
 * - service 返回 false：dispatcher 当作未知命令抛 CommandSyntaxException（brigadier 的语义）
 * - ConsoleCommandSource：永远 hasPermission=true，与 service 无关
 * - 多分支：requires false 的分支被剔除，其它分支仍可执行
 */
class CommandRequiresIntegrationTest {

    @Test
    fun requires_passes_when_permission_service_returns_true() {
        val registry = BrigadierCommandRegistry()
        val executed = AtomicInteger(0)

        registry.register(
            commands("ping") {
                requires { hasPermission("foo.ping") }
                executes { source ->
                    runBlocking { source.reply("pong") }
                    executed.incrementAndGet()
                    SINGLE_SUCCESS
                }
            }
        )

        val replies = mutableListOf<String>()
        val source = newMessageSource(
            permissionService = FakePermissionService { _, node, _ -> node == "foo.ping" },
            recordReply = { replies.add(it) },
        )

        val result = registry.dispatcher().execute("ping", source)
        assertEquals(SINGLE_SUCCESS, result)
        assertEquals(1, executed.get())
        assertEquals(listOf("pong"), replies)
    }

    @Test
    fun requires_blocks_when_permission_service_returns_false() {
        val registry = BrigadierCommandRegistry()
        val executed = AtomicInteger(0)

        registry.register(
            commands("ban") {
                requires { hasPermission("admin.ban") }
                executes { _ ->
                    executed.incrementAndGet()
                    SINGLE_SUCCESS
                }
            }
        )

        val source = newMessageSource(
            permissionService = FakePermissionService { _, _, _ -> false },
            recordReply = { },
        )

        // brigadier 在没有候选可执行时抛 CommandSyntaxException（unknown command）
        assertThrows(CommandSyntaxException::class.java) {
            registry.dispatcher().execute("ban", source)
        }
        assertEquals(0, executed.get())
    }

    @Test
    fun console_source_passes_requires_unconditionally() {
        val registry = BrigadierCommandRegistry()
        val executed = AtomicInteger(0)
        val replies = mutableListOf<String>()

        registry.register(
            commands("op-only") {
                requires { hasPermission("op.only") }
                executes { source ->
                    runBlocking { source.reply("ok") }
                    executed.incrementAndGet()
                    SINGLE_SUCCESS
                }
            }
        )

        // ConsoleCommandSource.hasPermission 恒返回 true
        val console = ConsoleCommandSource(output = { replies.add(it) })
        val result = registry.dispatcher().execute("op-only", console)
        assertEquals(SINGLE_SUCCESS, result)
        assertEquals(1, executed.get())
        assertEquals(listOf("ok"), replies)
    }

    @Test
    fun multiple_branches_pick_authorized_one() {
        // 注册两个独立顶层命令：ban 需要 admin.ban，ping 不需要权限
        val registry = BrigadierCommandRegistry()
        val banCalls = AtomicInteger(0)
        val pingCalls = AtomicInteger(0)

        registry.register(
            commands("ban") {
                requires { hasPermission("admin.ban") }
                executes { _ ->
                    banCalls.incrementAndGet()
                    SINGLE_SUCCESS
                }
            }
        )
        registry.register(
            commands("ping") {
                executes { _ ->
                    pingCalls.incrementAndGet()
                    SINGLE_SUCCESS
                }
            }
        )

        val source = newMessageSource(
            permissionService = FakePermissionService { _, _, _ -> false }, // 全拒
            recordReply = { },
        )

        // ban 应被 requires 剔除
        assertThrows(CommandSyntaxException::class.java) {
            registry.dispatcher().execute("ban", source)
        }
        assertEquals(0, banCalls.get())

        // ping 没声明 requires，仍可执行
        val r = registry.dispatcher().execute("ping", source)
        assertEquals(SINGLE_SUCCESS, r)
        assertEquals(1, pingCalls.get())
    }

    /**
     * 构造一个 [MessageCommandSource]：用 [PrivateMessageEvent] + 收集 reply 文本的 fake bot client。
     * subject 默认为 [UserSubject]，与 MessageDispatcher 私聊路径一致。
     */
    private fun newMessageSource(
        permissionService: PermissionService,
        recordReply: (String) -> Unit,
        senderId: Long = 10001L,
    ): MessageCommandSource {
        val bot = FakeBot(client = RecordingBotClient(recordReply))
        val event = PrivateMessageEvent(
            bot = bot,
            senderId = senderId,
            senderNickname = "tester",
            message = Message.text("dummy"),
            messageId = "m-1",
        )
        return MessageCommandSource(
            bot = bot,
            event = event,
            subject = UserSubject(senderId),
            permissionService = permissionService,
            segmentRefs = emptyList(),
        )
    }

    /**
     * 测试用 PermissionService：所有 mutate 方法不会被 require/execute 路径触发，
     * 调到即视为编程错误。
     */
    private class FakePermissionService(
        private val decide: (PermissionSubject, String, ContextSet) -> Boolean,
    ) : PermissionService {
        override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet): Boolean =
            decide(subject, node, ctx)

        override suspend fun setPermission(subject: PermissionSubject, node: String, value: Boolean, ctx: ContextSet) {
            error("setPermission should not be invoked from dispatcher.execute")
        }

        override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) {
            error("unsetPermission should not be invoked from dispatcher.execute")
        }
    }

    /** 最小 [Bot] fake，仅用于构造 [PrivateMessageEvent]。 */
    private class FakeBot(override val client: BotClient) : Bot {
        override val id: Long = 99999L
        override val platform: String = "test"
    }

    /**
     * 把 sendPrivateMessage 的 message 收集到外部 list；其余动作未被命令系统调到，
     * 走 BotClient 的 default UnsupportedOperationException 即可。
     */
    private class RecordingBotClient(private val record: (String) -> Unit) : BotClient {
        override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt {
            record(message.contentToString())
            return MessageReceipt(messageId = "m-out")
        }

        override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt {
            record(message.contentToString())
            return MessageReceipt(messageId = "m-out")
        }
    }
}
