package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.message.Message
import java.util.concurrent.atomic.AtomicInteger

class RateLimitedActionSenderTest {

    private class CountingSender : OneBotActionSender {
        val invocations = AtomicInteger(0)
        val seenActions = mutableListOf<String>()
        override suspend fun sendAction(action: OneBotAction<*>): JsonElement {
            invocations.incrementAndGet()
            seenActions += action.action
            return JsonObject(emptyMap())
        }
    }

    @Test
    fun `send 类动作会先 acquire 再转发`() = runBlocking {
        val delegate = CountingSender()
        // 用一个高速率 limiter，确保 acquire 不会真实等待
        val limiter = SendRateLimiter(perSecond = 1000.0, burst = 100, label = "t")
        val sender = RateLimitedActionSender(delegate, limiter)

        sender.sendAction(SendGroupMsg(123L, Message.text("hi")))
        sender.sendAction(SendPrivateMsg(456L, Message.text("hi")))

        assertEquals(listOf("send_group_msg", "send_private_msg"), delegate.seenActions)
        assertEquals(2, delegate.invocations.get())
    }

    @Test
    fun `非 send 类动作直通不消耗令牌`() = runBlocking {
        val delegate = CountingSender()
        // burst=1 + 极慢速率：如果 get_login_info 走限流，第二次会等很久
        val limiter = SendRateLimiter(perSecond = 0.01, burst = 1, label = "t")
        val sender = RateLimitedActionSender(delegate, limiter)

        val start = System.currentTimeMillis()
        // 连续多次查询/管理动作；不应被限流（即使 burst=1）
        repeat(5) { sender.sendAction(GetLoginInfo) }
        sender.sendAction(SetGroupBan(1L, 2L, 60))
        sender.sendAction(DeleteMsg("m1"))
        val elapsed = System.currentTimeMillis() - start

        assertEquals(7, delegate.invocations.get())
        assertTrue(elapsed < 200, "查询 / 管理动作不应被限流，实际耗时 ${elapsed}ms")
    }
}
