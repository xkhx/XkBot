package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import top.zoyn.xkbot.api.bot.BotActionException
import top.zoyn.xkbot.api.bot.ForwardNode
import top.zoyn.xkbot.api.message.Message

/**
 * 合并转发发送失败必须能被调用方感知。
 *
 * 旧行为只 warn 不抛异常，`sendGroupForwardMsg` / `sendPrivateForwardMsg` 返回 Unit，
 * 插件侧无法知道 OneBot 返回了 `status=failed`。这里覆盖 ok / failed / 畸形响应。
 */
class OneBotForwardMessageFailureTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val nodes = listOf(
        ForwardNode(userId = 12345L, nickname = "tester", content = Message.text("hello")),
    )

    @Test
    fun `sendGroupForwardMsg status ok 不抛异常`() = runBlocking {
        val client = OneBotBotClient(FakeSender("""
            {"status":"ok","retcode":0,"data":null}
        """.trimIndent()))

        assertDoesNotThrow {
            runBlocking { client.sendGroupForwardMsg(groupId = 10001L, nodes = nodes) }
        }
    }

    @Test
    fun `sendPrivateForwardMsg status ok 不抛异常`() = runBlocking {
        val client = OneBotBotClient(FakeSender("""
            {"status":"ok","retcode":0,"data":null}
        """.trimIndent()))

        assertDoesNotThrow {
            runBlocking { client.sendPrivateForwardMsg(userId = 10001L, nodes = nodes) }
        }
    }

    @Test
    fun `sendGroupForwardMsg status failed 抛 BotActionException 并保留错误字段`() = runBlocking {
        val client = OneBotBotClient(FakeSender("""
            {"status":"failed","retcode":1400,"message":"bad request","wording":"合并转发构造失败"}
        """.trimIndent()))

        val ex = assertThrows<BotActionException> {
            runBlocking { client.sendGroupForwardMsg(groupId = 10001L, nodes = nodes) }
        }

        assertEquals("send_group_forward_msg", ex.action)
        assertEquals("failed", ex.status)
        assertEquals("1400", ex.retcode)
        assertEquals("bad request", ex.oneBotMessage)
        assertEquals("合并转发构造失败", ex.wording)
        assertTrue(ex.message!!.contains("group=10001"), ex.message)
        assertTrue(ex.message!!.contains("nodes=1"), ex.message)
    }

    @Test
    fun `sendPrivateForwardMsg status failed 抛 BotActionException`() = runBlocking {
        val client = OneBotBotClient(FakeSender("""
            {"status":"failed","retcode":1200,"wording":"目标用户不存在"}
        """.trimIndent()))

        val ex = assertThrows<BotActionException> {
            runBlocking { client.sendPrivateForwardMsg(userId = 10001L, nodes = nodes) }
        }

        assertEquals("send_private_forward_msg", ex.action)
        assertEquals("failed", ex.status)
        assertEquals("1200", ex.retcode)
        assertEquals("目标用户不存在", ex.wording)
        assertTrue(ex.message!!.contains("user=10001"), ex.message)
    }

    @Test
    fun `响应非 JsonObject 时抛 BotActionException`() = runBlocking {
        val client = OneBotBotClient(FakeSender("[]"))

        val ex = assertThrows<BotActionException> {
            runBlocking { client.sendGroupForwardMsg(groupId = 10001L, nodes = nodes) }
        }

        assertEquals("send_group_forward_msg", ex.action)
        assertTrue(ex.message!!.contains("响应非 JsonObject"), ex.message)
    }

    @Test
    fun `响应缺少 status 时抛 BotActionException`() = runBlocking {
        val client = OneBotBotClient(FakeSender("""
            {"retcode":0,"data":null}
        """.trimIndent()))

        val ex = assertThrows<BotActionException> {
            runBlocking { client.sendPrivateForwardMsg(userId = 10001L, nodes = nodes) }
        }

        assertEquals("send_private_forward_msg", ex.action)
        assertTrue(ex.message!!.contains("缺少 status"), ex.message)
    }

    private inner class FakeSender(private val responseJson: String) : OneBotActionSender {
        override suspend fun sendAction(action: OneBotAction<*>): JsonElement =
            json.parseToJsonElement(responseJson)
    }
}
