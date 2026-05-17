package top.zoyn.xkbot.protocol.onebot

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.message.message

class MessageCodecTest {

    @Test
    fun `encode and decode round-trip via array`() {
        val msg = message {
            at(123456789L)
            text(" 你好")
            image(file = "abc.jpg", url = "https://x/abc.jpg")
        }
        val array = MessageCodec.encodeArray(msg)
        val decoded = MessageCodec.decodeArray(array)
        assertEquals(msg.segments, decoded.segments)
    }

    @Test
    fun `decode cq code string`() {
        val raw = "[CQ:at,qq=42] hi"
        val decoded = MessageCodec.decodeCq(raw)
        assertEquals(
            listOf<MessageSegment>(
                MessageSegment.At(42L),
                MessageSegment.Text(" hi"),
            ),
            decoded.segments,
        )
    }

    @Test
    fun `text message round-trip via cq`() {
        val msg = Message.text("hello")
        val cq = MessageCodec.encodeCq(msg)
        val decoded = MessageCodec.decodeCq(cq)
        assertEquals(msg.segments, decoded.segments)
    }
}
