package top.zoyn.xkbot.protocol.qqbot

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment
import top.zoyn.xkbot.api.message.message
import top.zoyn.xkbot.api.qqbot.QqSegments

class QqMessageCodecTest {

    @Test
    fun `入站 去掉了开头的空格 保证命令前缀可匹配`() = runBlocking {
        val segments = QqMessageCodec.decodeContent(" /help 参数") { 1L }
        assertEquals(" /help 参数".trim(), segments.filterIsInstance<MessageSegment.Text>().joinToString("") { it.text })
    }

    @Test
    fun `入站 解析 @某人 与 @全体`() = runBlocking {
        val segments = QqMessageCodec.decodeContent("hi <@ABC123> and <@all> end") { openId ->
            if (openId == "ABC123") 42L else 0L
        }

        assertEquals(5, segments.size)
        assertEquals(MessageSegment.Text("hi "), segments[0])
        assertEquals(MessageSegment.At(42L), segments[1])
        assertEquals(MessageSegment.Text(" and "), segments[2])
        assertEquals(MessageSegment.At(0L, all = true), segments[3])
        assertEquals(MessageSegment.Text(" end"), segments[4])
    }

    @Test
    fun `入站 只有占位符时也能解析`() = runBlocking {
        val segments = QqMessageCodec.decodeContent("<@U1>") { 7L }
        assertEquals(listOf(MessageSegment.At(7L)), segments)
    }

    @Test
    fun `入站 附件按 content_type 映射为对应段`() {
        val segments = QqMessageCodec.decodeAttachments(
            listOf(
                QqAttachment(url = "https://a/1.jpg", contentType = "image/jpeg"),
                QqAttachment(url = "https://a/v.silk", contentType = "voice", wavUrl = "https://a/v.wav"),
                QqAttachment(url = "https://a/2.mp4", contentType = "video/mp4"),
                QqAttachment(url = "https://a/f.zip", contentType = "file", filename = "f.zip", size = 10),
            ),
        )

        assertTrue(segments[0] is MessageSegment.Image)
        assertEquals("https://a/v.wav", (segments[1] as MessageSegment.Record).file)
        assertTrue(segments[2] is MessageSegment.Video)
        val custom = segments[3] as MessageSegment.Custom
        assertEquals("file", custom.type)
        assertEquals("f.zip", custom.data["filename"])
    }

    @Test
    fun `出站 纯文本为一条 msg_type 0`() {
        val out = QqMessageCodec.encode(Message.text("hello"))
        assertEquals(1, out.size)
        assertEquals(0, out[0].msgType)
        assertEquals("hello", out[0].text)
    }

    @Test
    fun `出站 图片单独成条 且带走其前面的文本`() {
        val out = QqMessageCodec.encode(
            message {
                text("看这张")
                image("https://a/1.jpg")
                text("后面的字")
            },
        )
        assertEquals(2, out.size)
        assertEquals(7, out[0].msgType)
        assertEquals("看这张", out[0].text)
        assertEquals(QqMediaSource.Url("https://a/1.jpg"), out[0].media?.source)
        assertEquals(1, out[0].media?.fileType)
        assertEquals(0, out[1].msgType)
        assertEquals("后面的字", out[1].text)
    }

    @Test
    fun `出站 多张图片拆成多条 每条一个媒体`() {
        val out = QqMessageCodec.encode(
            message {
                image("https://a/1.jpg")
                image("https://a/2.jpg")
            },
        )
        assertEquals(2, out.size)
        assertTrue(out.all { it.media != null })
        assertTrue(out.all { it.text.isEmpty() })
    }

    @Test
    fun `出站 引用只挂在第一条`() {
        val out = QqMessageCodec.encode(
            message {
                reply("REFIDX_1")
                text("a")
                image("https://a/1.jpg")
                text("b")
            },
        )
        assertEquals(2, out.size)
        assertEquals("REFIDX_1", out[0].replyTo)
        assertEquals(null, out[1].replyTo)
    }

    @Test
    fun `出站 base64 与本地路径的媒体来源识别`() {
        val out = QqMessageCodec.encode(
            message {
                image("base64://QUJD")
                record("C:/tmp/a.silk")
            },
        )
        assertEquals(QqMediaSource.Base64("QUJD"), out[0].media?.source)
        assertEquals(QqMediaSource.LocalFile("C:/tmp/a.silk"), out[1].media?.source)
        assertEquals(3, out[1].media?.fileType)
    }

    @Test
    fun `出站 Markdown 与按钮`() {
        val out = QqMessageCodec.encode(
            message {
                segment(QqSegments.markdown("# 标题"))
                segment(QqSegments.keyboard("""{"content":{}}"""))
            },
        )
        assertEquals(1, out.size)
        assertEquals(2, out[0].msgType)
        assertEquals("# 标题", out[0].markdown)
        assertEquals("""{"content":{}}""", out[0].keyboard)
    }

    @Test
    fun `出站 不支持的段降级为占位文本`() {
        val out = QqMessageCodec.encode(
            message {
                text("hi")
                face(1)
            },
        )
        assertEquals(1, out.size)
        assertEquals("hi[表情]", out[0].text)
    }

    @Test
    fun `出站 关闭降级时丢弃不支持的段`() {
        val out = QqMessageCodec.encode(message { text("hi"); face(1) }, degradeUnsupported = false)
        assertEquals("hi", out[0].text)
    }

    @Test
    fun `合并转发降级为 Markdown`() {
        val out = QqMessageCodec.encodeForwardAsMarkdown(
            listOf("小明" to "第一条", "小红" to "第二条"),
        )
        assertEquals(2, out.msgType)
        assertTrue(out.markdown!!.contains("**小明**：第一条"))
        assertTrue(out.markdown!!.contains("**小红**：第二条"))
    }
}
