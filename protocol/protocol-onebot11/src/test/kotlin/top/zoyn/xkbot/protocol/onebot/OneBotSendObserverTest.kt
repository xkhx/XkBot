package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import top.zoyn.xkbot.api.message.Message

/** 发送结果观察回调：私聊 / 群聊 / send_msg 的成功、失败状态、异常、超时与取消。 */
class OneBotSendObserverTest {

    private val json = Json { ignoreUnknownKeys = true }
    private val ok = """{"status":"ok","retcode":0,"data":{"message_id":7}}"""
    private val failed = """{"status":"failed","retcode":1200,"wording":"风控"}"""

    private class Recorder : SendObserver {
        val events = mutableListOf<String>()
        override fun onSend(selfId: Long, action: String, ok: Boolean) {
            events += "$selfId:$action:$ok"
        }
    }

    private inner class FixedSender(private val body: String) : OneBotActionSender {
        override suspend fun sendAction(action: OneBotAction<*>): JsonElement = json.parseToJsonElement(body)
    }

    @Test
    fun `成功与失败状态都报告 并带 selfId`() = runBlocking {
        val rec = Recorder()
        OneBotBotClient(FixedSender(ok), rec, selfIdProvider = { 3000100001L }).apply {
            sendGroupMessage(1L, Message.text("hi"))
            sendPrivateMessage(2L, Message.text("hi"))
            sendMessage("group", 1L, Message.text("hi"))
        }
        OneBotBotClient(FixedSender(failed), rec, selfIdProvider = { 3000100001L })
            .sendGroupMessage(1L, Message.text("hi"))
        assertEquals(
            listOf(
                "3000100001:send_group_msg:true",
                "3000100001:send_private_msg:true",
                "3000100001:send_msg:true",
                "3000100001:send_group_msg:false",
            ),
            rec.events,
        )
    }

    @Test
    fun `发送抛异常计为失败并原样抛出 普通取消不计`() = runBlocking {
        val rec = Recorder()
        val boom = OneBotBotClient({ throw IllegalStateException("连接已断开") }, rec)
        assertThrows<IllegalStateException> { runBlocking { boom.sendPrivateMessage(1L, Message.text("x")) } }

        val cancelled = OneBotBotClient({ throw CancellationException("关停") }, rec)
        assertThrows<CancellationException> { runBlocking { cancelled.sendGroupMessage(1L, Message.text("x")) } }

        assertEquals(listOf("0:send_private_msg:false"), rec.events)
    }

    @Test
    fun `sender 内部超时计为失败`() = runBlocking {
        val rec = Recorder()
        val inner = OneBotBotClient({ withTimeout(20) { delay(10_000); json.parseToJsonElement(ok) } }, rec)
        assertThrows<CancellationException> { runBlocking { inner.sendGroupMessage(1L, Message.text("x")) } }
        assertEquals(listOf("0:send_group_msg:false"), rec.events)
    }

    @Test
    fun `成功按确认上报且带消息 ID 业务失败按失败上报`() = runBlocking {
        val events = mutableListOf<top.zoyn.xkbot.api.bot.SentMessage>()
        val observer = top.zoyn.xkbot.api.bot.MessageSendObserver { events += it }

        OneBotBotClient(FixedSender(ok), null, { 7L }, observer).sendGroupMessage(1L, Message.text("hi"))
        OneBotBotClient(FixedSender(failed), null, { 7L }, observer).sendPrivateMessage(2L, Message.text("hi"))

        val confirmed = events[0]
        assertEquals(top.zoyn.xkbot.api.bot.SendResultStatus.CONFIRMED, confirmed.status)
        assertEquals("7", confirmed.messageId)
        assertEquals("group", confirmed.conversationType)
        assertEquals("1", confirmed.conversationId)

        val failedEvent = events[1]
        assertEquals(top.zoyn.xkbot.api.bot.SendResultStatus.FAILED, failedEvent.status)
        assertEquals(null, failedEvent.messageId)
        assertEquals("private", failedEvent.conversationType)
        assertEquals("send_private_msg", failedEvent.action)
    }

    @Test
    fun `发送超时按未知上报 不猜成功也不猜失败`() = runBlocking {
        val events = mutableListOf<top.zoyn.xkbot.api.bot.SentMessage>()
        val client = OneBotBotClient(
            sender = { withTimeout(20) { delay(10_000); json.parseToJsonElement(ok) } },
            selfIdProvider = { 3000100001L },
            messageObserver = top.zoyn.xkbot.api.bot.MessageSendObserver { events += it },
        )
        assertThrows<CancellationException> { runBlocking { client.sendGroupMessage(1L, Message.text("x")) } }

        val event = events.single()
        assertEquals(top.zoyn.xkbot.api.bot.SendResultStatus.UNKNOWN, event.status)
        assertEquals(null, event.messageId)
        assertEquals("send_group_msg", event.action)
        assertEquals("group", event.conversationType)
    }
}
