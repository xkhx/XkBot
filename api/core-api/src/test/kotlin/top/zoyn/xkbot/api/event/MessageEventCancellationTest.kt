package top.zoyn.xkbot.api.event

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.message.Message

/**
 * 消息事件取消语义：取消状态是实例级的，不影响 data class 的 equals / copy。
 */
class MessageEventCancellationTest {

    private val bot = object : Bot {
        override val id: Long = 10001L
        override val platform: String = "test"
        override val client: BotClient = object : BotClient {
            override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt =
                MessageReceipt(messageId = "1")

            override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt =
                MessageReceipt(messageId = "2")
        }
    }

    private fun group() = GroupMessageEvent(
        bot = bot,
        groupId = 20001L,
        senderId = 10002L,
        senderNickname = "tester",
        message = Message.text("hi"),
        messageId = "m1",
        timestamp = 0L,
    )

    private fun private() = PrivateMessageEvent(
        bot = bot,
        senderId = 10002L,
        senderNickname = "tester",
        message = Message.text("hi"),
        messageId = "m1",
        timestamp = 0L,
    )

    @Test
    fun `群消息默认可取消且未取消`() {
        val event = group()
        assertFalse(event.isCancelled)
        assertTrue(event is CancellableEvent)
    }

    @Test
    fun `取消后 isCancelled 为 true`() {
        val event = group()
        event.cancel()
        assertTrue(event.isCancelled)
    }

    @Test
    fun `取消不影响 equals 与 hashCode`() {
        val a = group()
        val b = group()
        a.cancel()
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }

    @Test
    fun `copy 出来的事件为未取消状态`() {
        val event = group()
        event.cancel()
        val copied = event.copy()
        assertFalse(copied.isCancelled)
    }

    @Test
    fun `私聊消息同样可取消`() {
        val event = private()
        assertFalse(event.isCancelled)
        event.cancel()
        assertTrue(event.isCancelled)
    }
}