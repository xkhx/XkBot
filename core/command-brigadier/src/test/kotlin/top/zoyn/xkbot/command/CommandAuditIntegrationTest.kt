package top.zoyn.xkbot.command

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.audit.CommandAuditSink
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.command.dsl.commands
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 验证 [BrigadierCommandRegistry] 把每次命令派发结果送到 [CommandAuditSink]：
 *
 * - QQ 群消息成功 → source=qq, ok=true, target 含 bot/group/sender/cmd
 * - QQ 私聊失败（非已注册命令）→ NotMatched 不上报
 * - 控制台命令成功 → source=console
 * - sink 为 null（默认）时不抛异常、不影响正常派发
 */
class CommandAuditIntegrationTest {

    private data class Captured(
        val source: String,
        val type: String,
        val target: String,
        val ok: Boolean,
        val message: String,
    )

    @Test
    fun `qq group command success records audit with bot group sender`() {
        val captured = CopyOnWriteArrayList<Captured>()
        val registry = BrigadierCommandRegistry(
            auditSinkProvider = {
                CommandAuditSink { source, type, target, ok, message ->
                    captured += Captured(source, type, target, ok, message)
                }
            },
        )
        registry.register(
            commands("ping") {
                executes { _ -> SINGLE_SUCCESS }
            },
        )

        val source = newGroupSource(senderId = 10001L, groupId = 99999L)
        runBlocking { registry.execute("ping", source) }

        assertEquals(1, captured.size)
        val entry = captured[0]
        assertEquals("qq", entry.source)
        assertEquals("command.dispatch", entry.type)
        assertTrue(entry.ok)
        assertTrue(entry.target.contains("bot=88888"), "target should embed botId, got: ${entry.target}")
        assertTrue(entry.target.contains("group=99999"), "target should embed groupId, got: ${entry.target}")
        assertTrue(entry.target.contains("sender=10001"), "target should embed senderId, got: ${entry.target}")
        assertTrue(entry.target.contains("cmd=ping"), "target should embed cmd, got: ${entry.target}")
        assertEquals("exit=1", entry.message)
    }

    @Test
    fun `console command success records audit with console source`() {
        val captured = CopyOnWriteArrayList<Captured>()
        val registry = BrigadierCommandRegistry(
            auditSinkProvider = {
                CommandAuditSink { source, type, target, ok, message ->
                    captured += Captured(source, type, target, ok, message)
                }
            },
        )
        registry.register(
            commands("status") {
                executes { _ -> SINGLE_SUCCESS }
            },
        )

        val source = ConsoleCommandSource(output = { /* swallow */ })
        runBlocking { registry.execute("status", source) }

        assertEquals(1, captured.size)
        val entry = captured[0]
        assertEquals("console", entry.source)
        assertEquals("command.dispatch", entry.type)
        assertTrue(entry.ok)
        assertEquals("cmd=status", entry.target)
    }

    @Test
    fun `not matched payload does not record audit`() {
        val captured = CopyOnWriteArrayList<Captured>()
        val registry = BrigadierCommandRegistry(
            auditSinkProvider = {
                CommandAuditSink { source, type, target, ok, message ->
                    captured += Captured(source, type, target, ok, message)
                }
            },
        )
        // 没注册任何命令 → "ping" 是 NotMatched

        val source = ConsoleCommandSource(output = { /* swallow */ })
        runBlocking { registry.execute("ping", source) }

        assertTrue(captured.isEmpty(), "NotMatched should not trigger audit, got: $captured")
    }

    @Test
    fun `failing command records ok false with cause message`() {
        val captured = CopyOnWriteArrayList<Captured>()
        val registry = BrigadierCommandRegistry(
            auditSinkProvider = {
                CommandAuditSink { source, type, target, ok, message ->
                    captured += Captured(source, type, target, ok, message)
                }
            },
        )
        registry.register(
            commands("boom") {
                executes { _ -> error("intentional failure") }
            },
        )

        val source = ConsoleCommandSource(output = { /* swallow */ })
        runBlocking { registry.execute("boom", source) }

        assertEquals(1, captured.size)
        val entry = captured[0]
        assertFalse(entry.ok)
        assertTrue(
            entry.message.contains("intentional failure") || entry.message.contains("失败"),
            "message should contain failure reason, got: ${entry.message}",
        )
    }

    @Test
    fun `default registry without audit sink does not throw`() {
        // 默认构造没有 auditSinkProvider，命令执行应正常工作不抛异常
        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("noop") {
                executes { _ -> SINGLE_SUCCESS }
            },
        )
        val source = ConsoleCommandSource(output = { /* swallow */ })
        val result = runBlocking { registry.execute("noop", source) }
        assertNotNull(result)
    }

    private fun newGroupSource(senderId: Long, groupId: Long): MessageCommandSource {
        val bot = FakeBot(client = NoopBotClient(), id = 88888L)
        val event = GroupMessageEvent(
            bot = bot,
            senderId = senderId,
            senderNickname = "tester",
            message = Message.text("dummy"),
            messageId = "m-1",
            groupId = groupId,
        )
        return MessageCommandSource(
            bot = bot,
            event = event,
            subject = UserSubject(senderId),
            permissionService = AlwaysAllowPermissionService,
            segmentRefs = emptyList(),
        )
    }

    @Suppress("unused")
    private fun newPrivateSource(senderId: Long = 10001L): MessageCommandSource {
        val bot = FakeBot(client = NoopBotClient(), id = 88888L)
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
            permissionService = AlwaysAllowPermissionService,
            segmentRefs = emptyList(),
        )
    }

    private class FakeBot(override val client: BotClient, override val id: Long) : Bot {
        override val platform: String = "test"
    }

    private class NoopBotClient : BotClient {
        override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt =
            MessageReceipt(messageId = "x")

        override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt =
            MessageReceipt(messageId = "x")
    }

    private object AlwaysAllowPermissionService : PermissionService {
        override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet): Boolean = true
        override suspend fun setPermission(
            subject: PermissionSubject,
            node: String,
            value: Boolean,
            ctx: ContextSet,
        ) = error("not used")
        override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) =
            error("not used")
    }
}
