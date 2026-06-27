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

    @Test
    fun `decode at all from cq`() {
        val decoded = MessageCodec.decodeCq("[CQ:at,qq=all]")
        assertEquals(listOf(MessageSegment.At(0L, all = true)), decoded.segments)
    }

    @Test
    fun `standard onebot segments round-trip via array`() {
        val msg = Message(
            listOf(
                MessageSegment.Rps,
                MessageSegment.Dice,
                MessageSegment.Shake,
                MessageSegment.Anonymous(ignore = true),
                MessageSegment.Share(
                    url = "https://example.com",
                    title = "标题",
                    content = "内容",
                    image = "https://example.com/a.png",
                ),
                MessageSegment.Contact(contactType = "group", id = "100100"),
                MessageSegment.Location(lat = "39.9", lon = "116.3", title = "位置", content = "描述"),
                MessageSegment.Image(
                    file = "https://example.com/a.jpg",
                    url = "https://download/a.jpg",
                    imageType = "flash",
                    cache = false,
                    proxy = true,
                    timeout = 10,
                ),
                MessageSegment.Record(
                    file = "a.silk",
                    magic = true,
                    url = "https://download/a.silk",
                    cache = true,
                    proxy = false,
                    timeout = 20,
                ),
                MessageSegment.Video(
                    file = "a.mp4",
                    url = "https://download/a.mp4",
                    cache = false,
                    proxy = true,
                    timeout = 30,
                ),
                MessageSegment.Poke(pokeType = 126, id = 2003, name = "戳一戳"),
                MessageSegment.Music(
                    musicType = "custom",
                    url = "https://example.com",
                    audio = "https://example.com/a.mp3",
                    title = "音乐",
                    image = "https://example.com/a.jpg",
                    content = "简介",
                ),
                MessageSegment.Node(
                    userId = 123L,
                    nickname = "alice",
                    content = Message.text("node text"),
                ),
            )
        )

        val decoded = MessageCodec.decodeArray(MessageCodec.encodeArray(msg))
        assertEquals(msg.segments, decoded.segments)
    }
}
