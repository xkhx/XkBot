package top.zoyn.xkbot.api.message

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * `Message` 的多态序列化回归测试。
 *
 * 历史模块会把整条消息按 `Message` 序列化后存库，因此任何段的序列化失败都会导致整批写入失败
 * （线上曾出现：`MessageSegment.Custom` 的 `type` 字段与多态判别键 `type` 冲突）。
 */
class MessageSerializationTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `包含自定义段的消息可以正常序列化与反序列化`() {
        val message = Message(
            listOf(
                MessageSegment.Text("看这个"),
                MessageSegment.Custom("json", mapOf("data" to "{\"app\":\"com.tencent.miniapp\"}")),
            ),
        )

        val encoded = json.encodeToString(Message.serializer(), message)
        // 判别键仍是 type（值为段的全限定类名），自定义段的原始类型落在 custom_type，两者不冲突
        assertTrue(encoded.contains("\"type\":\"${MessageSegment.Custom::class.qualifiedName}\""), encoded)
        assertTrue(encoded.contains("custom_type"), encoded)

        val decoded = json.decodeFromString(Message.serializer(), encoded)
        assertEquals(message, decoded)
        val custom = decoded.segments.filterIsInstance<MessageSegment.Custom>().single()
        assertEquals("json", custom.type)
        assertEquals("{\"app\":\"com.tencent.miniapp\"}", custom.data["data"])
    }

    @Test
    fun `常见段类型都能往返`() {
        val message = Message(
            listOf(
                MessageSegment.Text("hi"),
                MessageSegment.At(123L),
                MessageSegment.At(0L, all = true),
                MessageSegment.Image("https://example.com/a.png"),
                MessageSegment.Reply("m1"),
                MessageSegment.Face(1),
                MessageSegment.Record("https://example.com/a.amr"),
                MessageSegment.Custom("markdown", emptyMap()),
            ),
        )

        val decoded = json.decodeFromString(
            Message.serializer(),
            json.encodeToString(Message.serializer(), message),
        )
        assertEquals(message.segments.size, decoded.segments.size)
        assertEquals(message, decoded)
    }
}
