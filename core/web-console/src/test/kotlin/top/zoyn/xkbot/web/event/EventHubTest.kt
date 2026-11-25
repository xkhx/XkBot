package top.zoyn.xkbot.web.event

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EventHubTest {

    @Test
    fun `省略 topics 匹配全部`() {
        assertTrue(TopicFilter.parse(null).matches("audit.appended"))
        assertTrue(TopicFilter.parse("  ").matches("plugin.x.y"))
        assertTrue(TopicFilter.parse("*").matches("bot.state"))
    }

    @Test
    fun `精确主题与末段通配`() {
        val f = TopicFilter.parse("audit.appended, plugin.signin.*")
        assertTrue(f.matches("audit.appended"))
        assertTrue(f.matches("plugin.signin.updated"))
        assertTrue(f.matches("plugin.signin.a.b"))
        assertFalse(f.matches("plugin.signin"), "通配不匹配前缀本身")
        assertFalse(f.matches("plugin.signinx.updated"))
        assertFalse(f.matches("bot.state"))
    }

    @Test
    fun `非法模式被忽略`() {
        val f = TopicFilter.parse("plugin.*.updated,sign*,a..b")
        assertFalse(f.matches("plugin.signin.updated"))
        assertFalse(f.matches("signin"))
        assertFalse(f.matches("a..b"))
        assertTrue(TopicFilter.parse("plugin.*.x,bot.state").matches("bot.state"))
    }

    @Test
    fun `订阅只收到匹配主题 帧携带 topic ts data`() = runBlocking {
        val hub = EventHub(clock = { 1234L })
        val received = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { hub.subscribe(TopicFilter.parse("bot.state,plugin.signin.*")).take(2).toList() }
        }
        while (hub.subscriberCount == 0) yield()
        hub.publish("audit.appended", JsonPrimitive(1))
        hub.publish("bot.state", BotStateEvent(selfId = 42, connected = false, sessionLabel = "forward:ws://x"))
        hub.publish("plugin.other.updated", JsonPrimitive(2))
        hub.publish("plugin.signin.updated", JsonPrimitive(3))
        val frames = received.await()
        assertEquals(listOf("bot.state", "plugin.signin.updated"), frames.map { it.topic })
        assertEquals(1234L, frames[0].ts)
        val data = frames[0].data.jsonObject
        assertEquals("42", data["selfId"]!!.jsonPrimitive.content)
        assertEquals("false", data["connected"]!!.jsonPrimitive.content)
        assertEquals("forward:ws://x", data["sessionLabel"]!!.jsonPrimitive.content)
    }

    @Test
    fun `无订阅者时发布不阻塞`() {
        val hub = EventHub()
        repeat(EventHub.BUFFER_CAPACITY * 4) { hub.publish("x", JsonPrimitive(it)) }
    }
}
