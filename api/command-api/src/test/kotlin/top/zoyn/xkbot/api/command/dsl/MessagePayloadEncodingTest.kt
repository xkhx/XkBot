package top.zoyn.xkbot.api.command.dsl

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment

/**
 * 验证 [MessagePayloadEncoding.encodeWithPlaceholders] 把消息段切成 payload + 段索引表的逻辑。
 */
class MessagePayloadEncodingTest {

    @Test
    fun textOnlyKeepsAsIs() {
        val msg = Message(listOf(MessageSegment.Text("/ping arg")))
        val (text, refs) = MessagePayloadEncoding.encodeWithPlaceholders(msg)
        assertEquals("/ping arg", text)
        assertEquals(emptyList<MessageSegment>(), refs)
    }

    @Test
    fun nonTextSegmentsBecomePlaceholders() {
        val msg = Message(
            listOf(
                MessageSegment.Text("/ban "),
                MessageSegment.At(qq = 12345),
                MessageSegment.Text(" 5m "),
                MessageSegment.At(qq = 67890),
            ),
        )
        val (text, refs) = MessagePayloadEncoding.encodeWithPlaceholders(msg)
        // 占位符格式：\u0000<idx>\u0000
        assertEquals("/ban \u00000\u0000 5m \u00001\u0000", text)
        assertEquals(2, refs.size)
        assertEquals(MessageSegment.At(qq = 12345), refs[0])
        assertEquals(MessageSegment.At(qq = 67890), refs[1])
    }

    @Test
    fun mixedSegmentsKeepIndexOrder() {
        val msg = Message(
            listOf(
                MessageSegment.Image(file = "1.png"),
                MessageSegment.Text("hello"),
                MessageSegment.Reply(messageId = "abc"),
            ),
        )
        val (text, refs) = MessagePayloadEncoding.encodeWithPlaceholders(msg)
        assertEquals("\u00000\u0000hello\u00001\u0000", text)
        assertEquals(2, refs.size)
        assertEquals("image", refs[0].type)
        assertEquals("reply", refs[1].type)
    }
}
