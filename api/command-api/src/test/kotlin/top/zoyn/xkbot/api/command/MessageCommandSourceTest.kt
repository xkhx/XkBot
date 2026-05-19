package top.zoyn.xkbot.api.command

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject

/**
 * C-2：[CommandSource.defaultContext] 派生与 [CommandSource.hasPermission] 合并语义。
 */
class MessageCommandSourceTest {

    private val bot = TestBot(id = 999L)

    @Test
    fun `private message source default context contains bot and channel=private`() {
        val source = privateSource(senderId = 1L)
        val ctx = source.defaultContext.toMap()
        assertEquals("999", ctx["bot"])
        assertEquals("private", ctx["channel"])
        assertNull(ctx["qq-group"], "私聊不应有 qq-group")
    }

    @Test
    fun `group message source default context contains bot channel=group qq-group`() {
        val source = groupSource(groupId = 12345L, senderId = 1L)
        val ctx = source.defaultContext.toMap()
        assertEquals("999", ctx["bot"])
        assertEquals("group", ctx["channel"])
        assertEquals("12345", ctx["qq-group"])
    }

    @Test
    fun `console source default context contains channel=console`() {
        val source = ConsoleCommandSource()
        val ctx = source.defaultContext.toMap()
        assertEquals("console", ctx["channel"])
    }

    @Test
    fun `hasPermission without ctx uses default context`() = runBlocking {
        val captured = CapturingPermissionService()
        val source = MessageCommandSource(
            bot = bot,
            event = GroupMessageEvent(
                bot = bot,
                groupId = 12345L,
                senderId = 1L,
                senderNickname = "tester",
                message = Message.text("dummy"),
                messageId = "m-1",
            ),
            subject = GroupMemberSubject(12345L, 1L),
            permissionService = captured,
        )

        source.hasPermission("foo.bar")

        val ctx = captured.lastCtx?.toMap() ?: error("hasPermission 未调用")
        assertEquals("999", ctx["bot"])
        assertEquals("group", ctx["channel"])
        assertEquals("12345", ctx["qq-group"])
    }

    @Test
    fun `hasPermission with explicit ctx merges and overrides default`() = runBlocking {
        val captured = CapturingPermissionService()
        val source = groupSource(groupId = 12345L, senderId = 1L, service = captured)
        // 显式传一个 ctx，覆盖 channel + 添加新 key
        val explicit = ContextSet.EMPTY.with("channel", "override").with("custom", "x")
        source.hasPermission("foo.bar", explicit)

        val ctx = captured.lastCtx?.toMap() ?: error("hasPermission 未调用")
        assertEquals("999", ctx["bot"], "未覆盖的 default key 应保留")
        assertEquals("12345", ctx["qq-group"], "未覆盖的 default key 应保留")
        assertEquals("override", ctx["channel"], "用户 ctx 应覆盖 default 的同名 key")
        assertEquals("x", ctx["custom"], "用户 ctx 的新 key 应保留")
    }

    @Test
    fun `console source hasPermission always true regardless of node`() = runBlocking {
        val source = ConsoleCommandSource()
        assertTrue(source.hasPermission("any.node.here"))
        assertTrue(source.hasPermission("any.node", ContextSet.EMPTY.with("k", "v")))
    }

    @Test
    fun `passing defaultContext explicitly does not double-merge`() = runBlocking {
        val captured = CapturingPermissionService()
        val source = groupSource(groupId = 12345L, senderId = 1L, service = captured)
        // 显式把 defaultContext 自身传进去，应走快速路径，避免 merge 出现重复 entry
        source.hasPermission("foo.bar", source.defaultContext)
        assertSame(source.defaultContext, captured.lastCtx)
    }

    private fun privateSource(senderId: Long, service: PermissionService = NoopPermissionService): MessageCommandSource =
        MessageCommandSource(
            bot = bot,
            event = PrivateMessageEvent(
                bot = bot,
                senderId = senderId,
                senderNickname = null,
                message = Message.EMPTY,
                messageId = "",
            ),
            subject = UserSubject(senderId),
            permissionService = service,
        )

    private fun groupSource(groupId: Long, senderId: Long, service: PermissionService = NoopPermissionService): MessageCommandSource =
        MessageCommandSource(
            bot = bot,
            event = GroupMessageEvent(
                bot = bot,
                groupId = groupId,
                senderId = senderId,
                senderNickname = "g",
                message = Message.text("dummy"),
                messageId = "m",
            ),
            subject = GroupMemberSubject(groupId, senderId),
            permissionService = service,
        )

    private object NoopPermissionService : PermissionService {
        override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet): Boolean = true
        override suspend fun setPermission(subject: PermissionSubject, node: String, value: Boolean, ctx: ContextSet) = Unit
        override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = Unit
    }

    private class CapturingPermissionService : PermissionService {
        var lastCtx: ContextSet? = null
        override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet): Boolean {
            lastCtx = ctx
            return true
        }

        override suspend fun setPermission(subject: PermissionSubject, node: String, value: Boolean, ctx: ContextSet) = Unit
        override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = Unit
    }

    private class TestBot(override val id: Long) : Bot {
        override val platform: String = "test"
        override val client: BotClient = object : BotClient {
            override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt = MessageReceipt(null)
            override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt = MessageReceipt(null)
        }
    }
}
