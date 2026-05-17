package top.zoyn.xkbot.console

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.ConsoleSubject
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment

class ConsoleCommandSourceTest {

    @Test
    fun replyTextWritesToOutput() {
        val captured = StringBuilder()
        val src = ConsoleCommandSource(output = { captured.appendLine(it) })
        runBlocking { src.reply("hello") }
        assertEquals("hello\n", captured.toString())
    }

    @Test
    fun replyMessageRendersWithCQPlaceholders() {
        val captured = StringBuilder()
        val src = ConsoleCommandSource(output = { captured.appendLine(it) })
        val msg = Message(
            listOf(
                MessageSegment.Text("hi "),
                MessageSegment.At(qq = 12345),
            )
        )
        runBlocking { src.reply(msg) }
        // contentToString 把 At 段转成 [CQ:at,qq=12345]
        assertTrue(captured.toString().contains("hi [CQ:at,qq=12345]"))
    }

    @Test
    fun hasPermissionAlwaysTrue() {
        val src = ConsoleCommandSource()
        runBlocking {
            assertTrue(src.hasPermission("admin.anything"))
            assertTrue(src.hasPermission("foo"))
        }
    }

    @Test
    fun subjectIsConsoleSubject() {
        val src = ConsoleCommandSource()
        assertEquals(ConsoleSubject, src.subject)
    }

    @Test
    fun segmentRefsAlwaysEmpty() {
        val src = ConsoleCommandSource()
        assertTrue(src.segmentRefs.isEmpty())
    }
}
