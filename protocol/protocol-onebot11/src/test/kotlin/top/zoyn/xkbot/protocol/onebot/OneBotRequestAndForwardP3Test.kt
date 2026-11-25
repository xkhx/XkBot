package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import top.zoyn.xkbot.api.bot.BotActionException
import top.zoyn.xkbot.api.bot.ForwardNode
import top.zoyn.xkbot.api.message.Message

/**
 * 依赖 onebot-p3.patch 的行为：
 * - 合并转发也报告给 [SendObserver]（失败时先计数再抛 [BotActionException]）
 * - handleFriendRequest / handleGroupRequest 在上游返回失败时抛 [BotActionException]
 */
class OneBotRequestAndForwardP3Test {

    private val json = Json { ignoreUnknownKeys = true }
    private val ok = """{"status":"ok","retcode":0,"data":null}"""
    private val failed = """{"status":"failed","retcode":100,"wording":"flag 已失效"}"""
    private val nodes = listOf(ForwardNode(1L, "n", Message.text("x")))

    private inner class FixedSender(private val body: String) : OneBotActionSender {
        override suspend fun sendAction(action: OneBotAction<*>): JsonElement = json.parseToJsonElement(body)
    }

    @Test
    fun `合并转发成功与失败都计数`() = runBlocking {
        val events = mutableListOf<String>()
        val obs = SendObserver { id, action, ok -> events += "$id:$action:$ok" }
        OneBotBotClient(FixedSender(ok), obs, selfIdProvider = { 9L }).sendGroupForwardMsg(1L, nodes)
        assertThrows<BotActionException> {
            runBlocking {
                OneBotBotClient(FixedSender(failed), obs, selfIdProvider = { 9L }).sendPrivateForwardMsg(2L, nodes)
            }
        }
        assertEquals(listOf("9:send_group_forward_msg:true", "9:send_private_forward_msg:false"), events)
    }

    @Test
    fun `处理申请失败抛 BotActionException 成功不抛`() = runBlocking {
        val good = OneBotBotClient(FixedSender(ok))
        assertDoesNotThrow { runBlocking { good.handleFriendRequest("f", true, null) } }
        assertDoesNotThrow { runBlocking { good.handleGroupRequest("g", "add", false, "no") } }

        val bad = OneBotBotClient(FixedSender(failed))
        val e1 = assertThrows<BotActionException> { runBlocking { bad.handleFriendRequest("f", true, null) } }
        assertEquals("set_friend_add_request", e1.action)
        assertEquals("flag 已失效", e1.wording)
        val e2 = assertThrows<BotActionException> { runBlocking { bad.handleGroupRequest("g", "invite", true, null) } }
        assertEquals("set_group_add_request", e2.action)
    }
}
