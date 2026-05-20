package top.zoyn.xkbot.api.message

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 验证 [Message.toLogString] 的可读化映射，覆盖任务文档列出的全部段类型。
 */
class MessageToLogStringTest {

    @Test
    fun `纯文本原样输出`() {
        val msg = Message.text("hello world")
        assertEquals("hello world", msg.toLogString())
    }

    @Test
    fun `at 输出 At 加账号`() {
        val msg = message { at(114514) }
        assertEquals("[At:114514]", msg.toLogString())
    }

    @Test
    fun `at qq 等于 0 视为 At All`() {
        // OneBot 协议层把 [CQ:at,qq=all] 解码为 At(qq=0L)
        val msg = message { at(0L) }
        assertEquals("[At:All]", msg.toLogString())
    }

    @Test
    fun `at qq 为负数也视为 At All 兜底`() {
        val msg = message { at(-1L) }
        assertEquals("[At:All]", msg.toLogString())
    }

    @Test
    fun `image url 输出 URL`() {
        val msg = message { image(file = "abc.png", url = "https://example.com/a.png") }
        assertEquals("[Image:https://example.com/a.png]", msg.toLogString())
    }

    @Test
    fun `image 仅 file 是 http 也走 URL`() {
        val msg = message { image(file = "https://cdn.example.com/x.jpg") }
        assertEquals("[Image:https://cdn.example.com/x.jpg]", msg.toLogString())
    }

    @Test
    fun `image base64 输出 size`() {
        val payload = "AAAAAAAAAAA"
        val msg = message { image(file = "base64://$payload") }
        assertEquals("[Image:base64,size=${payload.length}]", msg.toLogString())
    }

    @Test
    fun `image 本地文件路径`() {
        val msg = message { image(file = "D:/images/a.png") }
        assertEquals("[Image:file=D:/images/a.png]", msg.toLogString())
    }

    @Test
    fun `reply 输出 id`() {
        val msg = message { reply("abcd1234") }
        assertEquals("[Reply:abcd1234]", msg.toLogString())
    }

    @Test
    fun `face 输出 id`() {
        val msg = message { face(178) }
        assertEquals("[Face:178]", msg.toLogString())
    }

    @Test
    fun `forward 空 id 输出 ForwardMsg`() {
        val msg = message { forwardId("") }
        assertEquals("[ForwardMsg]", msg.toLogString())
    }

    @Test
    fun `forward 有 id 时输出 id`() {
        val msg = message { forwardId("res-id-001") }
        assertEquals("[ForwardMsg:res-id-001]", msg.toLogString())
    }

    @Test
    fun `record 输出 file`() {
        val msg = message { record("voice.silk") }
        assertEquals("[Record:file=voice.silk]", msg.toLogString())
    }

    @Test
    fun `json 仅占位`() {
        val msg = message { json("""{"app":"com.tencent.miniapp"}""") }
        assertEquals("[Json]", msg.toLogString())
    }

    @Test
    fun `custom 段输出 type 与 data`() {
        val seg = MessageSegment.Custom(type = "video", data = mapOf("file" to "v.mp4", "size" to "1024"))
        val msg = message { segment(seg) }
        assertEquals("[video:file=v.mp4,size=1024]", msg.toLogString())
    }

    @Test
    fun `custom 段无 data 时只输出 type`() {
        val seg = MessageSegment.Custom(type = "shake")
        val msg = message { segment(seg) }
        assertEquals("[shake]", msg.toLogString())
    }

    @Test
    fun `多段组合输出`() {
        val msg = message {
            at(114514)
            text(" hello ")
            reply("abcd1234")
            text(" ")
            forwardId("")
        }
        assertEquals("[At:114514] hello [Reply:abcd1234] [ForwardMsg]", msg.toLogString())
    }

    @Test
    fun `任务文档示例 1`() {
        val msg = message {
            text("hello ")
            image(file = "abc.png", url = "https://example.com/a.png")
        }
        assertEquals("hello [Image:https://example.com/a.png]", msg.toLogString())
    }

    @Test
    fun `空消息输出空串`() {
        assertEquals("", Message.EMPTY.toLogString())
    }
}
