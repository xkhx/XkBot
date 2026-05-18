package top.zoyn.xkbot.api.command.dsl

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.exceptions.CommandSyntaxException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.QQUser
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject
import java.time.Duration

/**
 * 验证自定义 ArgumentType（[user]/[group]/[duration]/[messageRest]）的字面量与占位符路径。
 */
class SegmentArgumentTypesTest {

    private fun makeSource(segmentRefs: List<MessageSegment> = emptyList()): CommandSource {
        val bot = TestBot()
        val event = PrivateMessageEvent(
            bot = bot,
            senderId = 1L,
            senderNickname = null,
            message = Message.EMPTY,
            messageId = "",
        )
        return MessageCommandSource(
            bot = bot,
            event = event,
            subject = UserSubject(1L),
            permissionService = NoopPermissionService,
            segmentRefs = segmentRefs,
        )
    }

    @Test
    fun userParsesLiteralWithAt() {
        val dispatcher = CommandDispatcher<CommandSource>()
        var captured: QQUser? = null
        val node = commands("ban") {
            argument("target", user()) {
                executes { ctx ->
                    captured = ctx.userArg("target")
                    1
                }
            }
        }
        dispatcher.root.addChild(node)
        dispatcher.execute("ban @123456", makeSource())
        assertEquals(QQUser(123456L), captured)
    }

    @Test
    fun userParsesLiteralWithoutAt() {
        val dispatcher = CommandDispatcher<CommandSource>()
        var captured: QQUser? = null
        val node = commands("ban") {
            argument("target", user()) {
                executes { ctx ->
                    captured = ctx.userArg("target")
                    1
                }
            }
        }
        dispatcher.root.addChild(node)
        dispatcher.execute("ban 7777", makeSource())
        assertEquals(QQUser(7777L), captured)
    }

    @Test
    fun userParsesPlaceholderToAtSegment() {
        val dispatcher = CommandDispatcher<CommandSource>()
        var captured: QQUser? = null
        val node = commands("ban") {
            argument("target", user()) {
                executes { ctx ->
                    captured = ctx.userArg("target")
                    1
                }
            }
        }
        dispatcher.root.addChild(node)
        // 占位符 \u00000\u0000 → segmentRefs[0] = At(qq=88888)
        val refs = listOf<MessageSegment>(MessageSegment.At(qq = 88888L))
        dispatcher.execute("ban \u00000\u0000", makeSource(refs))
        assertEquals(QQUser(88888L), captured)
    }

    @Test
    fun userRejectsInvalidLiteral() {
        val dispatcher = CommandDispatcher<CommandSource>()
        val node = commands("ban") {
            argument("target", user()) {
                executes { 1 }
            }
        }
        dispatcher.root.addChild(node)
        assertThrows(CommandSyntaxException::class.java) {
            dispatcher.execute("ban abc", makeSource())
        }
    }

    @Test
    fun groupParsesPositive() {
        val dispatcher = CommandDispatcher<CommandSource>()
        var captured: Long = 0
        val node = commands("g") {
            argument("id", group()) {
                executes { ctx ->
                    captured = ctx.getArgument("id", java.lang.Long::class.java).toLong()
                    1
                }
            }
        }
        dispatcher.root.addChild(node)
        dispatcher.execute("g 12345678", makeSource())
        assertEquals(12345678L, captured)
    }

    @Test
    fun durationParsesAllUnits() {
        val cases = mapOf(
            "5s" to Duration.ofSeconds(5),
            "10m" to Duration.ofMinutes(10),
            "2h" to Duration.ofHours(2),
            "1d" to Duration.ofDays(1),
        )
        for ((input, expected) in cases) {
            val dispatcher = CommandDispatcher<CommandSource>()
            var captured: Duration? = null
            val node = commands("d") {
                argument("dur", duration()) {
                    executes { ctx ->
                        captured = ctx.getArgument("dur", Duration::class.java)
                        1
                    }
                }
            }
            dispatcher.root.addChild(node)
            dispatcher.execute("d $input", makeSource())
            assertEquals(expected, captured, "input=$input")
        }
    }

    @Test
    fun durationRejectsUnknownUnit() {
        val dispatcher = CommandDispatcher<CommandSource>()
        val node = commands("d") {
            argument("dur", duration()) {
                executes { 1 }
            }
        }
        dispatcher.root.addChild(node)
        assertThrows(CommandSyntaxException::class.java) {
            dispatcher.execute("d 5x", makeSource())
        }
    }

    @Test
    fun messageRestSwallowsTailAndDecodesPlaceholders() {
        val dispatcher = CommandDispatcher<CommandSource>()
        var captured: Message? = null
        val node = commands("say") {
            argument("rest", messageRest()) {
                executes { ctx ->
                    captured = ctx.messageArg("rest")
                    1
                }
            }
        }
        dispatcher.root.addChild(node)
        // 输入：say hello \u00000\u0000 world
        val refs = listOf<MessageSegment>(MessageSegment.At(qq = 999L))
        dispatcher.execute("say hello \u00000\u0000 world", makeSource(refs))
        val msg: Message = requireNotNull(captured) { "rest 应被解析" }
        // 解码后：Text("hello ") + At(999) + Text(" world")
        assertEquals(3, msg.size)
        assertEquals("hello ", (msg[0] as MessageSegment.Text).text)
        assertEquals(MessageSegment.At(qq = 999L), msg[1])
        assertEquals(" world", (msg[2] as MessageSegment.Text).text)
    }

    // ---------- 测试用 stub ----------

    private object NoopPermissionService : PermissionService {
        override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet): Boolean = true
        override suspend fun setPermission(subject: PermissionSubject, node: String, value: Boolean, ctx: ContextSet) = Unit
        override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = Unit
    }

    private class TestBot : Bot {
        override val id: Long = 0L
        override val platform: String = "test"
        override val client: BotClient = object : BotClient {
            override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt = MessageReceipt(null)
            override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt = MessageReceipt(null)
        }
    }
}
