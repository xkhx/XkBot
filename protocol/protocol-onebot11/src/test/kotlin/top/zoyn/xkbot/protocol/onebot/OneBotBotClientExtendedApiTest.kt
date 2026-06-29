package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.GroupHonorType
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.MessageSegment

class OneBotBotClientExtendedApiTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `query APIs parse common response models`() = runBlocking {
        val sender = QueueSender(
            """{"status":"ok","data":{"group_id":100,"group_name":"群","member_count":3,"max_member_count":200}}""",
            """{"status":"ok","data":[{"user_id":1,"nickname":"a","remark":"ra"}]}""",
            """{"status":"ok","data":{"user_id":2,"nickname":"b","sex":"male","age":18}}""",
            """{"status":"ok","data":{"message":[{"type":"text","data":{"text":"hello"}}]}}""",
            """
            {"status":"ok","data":{"group_id":100,
              "current_talkative":{"user_id":1,"nickname":"龙王","avatar":"url","day_count":7},
              "talkative_list":[{"user_id":2,"nickname":"旧龙王","avatar":"url2","description":"desc"}]}}
            """.trimIndent(),
        )
        val client = OneBotBotClient(sender)

        val group = client.getGroupInfo(100, noCache = true)
        assertEquals(100L, group?.groupId)
        assertEquals("群", group?.groupName)

        val friends = client.getFriendList()
        assertEquals(1L, friends.single().userId)
        assertEquals("ra", friends.single().remark)

        val stranger = client.getStrangerInfo(2)
        assertEquals("male", stranger?.sex)
        assertEquals(18, stranger?.age)

        val forward = client.getForwardMessage("forward-id")
        assertEquals(Message.text("hello"), forward?.message)

        val honor = client.getGroupHonorInfo(100, GroupHonorType.ALL)
        assertEquals(1L, honor?.currentTalkative?.userId)
        assertEquals(7, honor?.currentTalkative?.dayCount)
        assertEquals("desc", honor?.talkativeList?.single()?.description)
    }

    @Test
    fun `resource and status APIs parse responses`() = runBlocking {
        val sender = QueueSender(
            """{"status":"ok","data":{"file":"/tmp/a.jpg"}}""",
            """{"status":"ok","data":{"file":"/tmp/a.mp3"}}""",
            """{"status":"ok","data":{"yes":true}}""",
            """{"status":"ok","data":{"yes":0}}""",
            """{"status":"ok","data":{"online":true,"good":"yes","extra":"value"}}""",
            """{"status":"ok","data":{"app_name":"napcat","app_version":"1.0","protocol_version":"v11"}}""",
        )
        val client = OneBotBotClient(sender)

        assertEquals("/tmp/a.jpg", client.getImage("a.jpg")?.file)
        assertEquals("/tmp/a.mp3", client.getRecord("a.silk", "mp3")?.file)
        assertTrue(client.canSendImage())
        assertFalse(client.canSendRecord())
        val status = client.getStatus()
        assertEquals(true, status?.online)
        assertEquals(true, status?.good)
        assertEquals("value", status?.raw?.get("extra"))
        val version = client.getVersionInfo()
        assertEquals("napcat", version?.appName)
        assertEquals("1.0", version?.appVersion)
        assertEquals("v11", version?.protocolVersion)
    }

    @Test
    fun `management APIs send expected actions and params`() = runBlocking {
        val sender = RecordingSender()
        val client = OneBotBotClient(sender)

        client.setGroupAdmin(1, 2, false)
        client.setGroupCard(1, 2, "card")
        client.setGroupName(1, "name")
        client.leaveGroup(1, dismiss = true)
        client.setGroupSpecialTitle(1, 2, "title", 60)
        client.setGroupAnonymous(1, false)
        client.setGroupAnonymousBan(1, "flag", 600)
        client.cleanCache()

        assertEquals(
            listOf(
                "set_group_admin",
                "set_group_card",
                "set_group_name",
                "set_group_leave",
                "set_group_special_title",
                "set_group_anonymous",
                "set_group_anonymous_ban",
                "clean_cache",
            ),
            sender.actions.map { it.first },
        )
        assertEquals("false", sender.actions[0].second.primitive("enable"))
        assertEquals("card", sender.actions[1].second.primitive("card"))
        assertEquals("name", sender.actions[2].second.primitive("group_name"))
        assertEquals("true", sender.actions[3].second.primitive("is_dismiss"))
        assertEquals("title", sender.actions[4].second.primitive("special_title"))
        assertEquals("60", sender.actions[4].second.primitive("duration"))
        assertEquals("false", sender.actions[5].second.primitive("enable"))
        assertEquals("flag", sender.actions[6].second.primitive("flag"))
        assertEquals("600", sender.actions[6].second.primitive("duration"))
    }

    @Test
    fun `send_msg and send_like send expected actions and params`() = runBlocking {
        val sender = RecordingSender()
        val client = OneBotBotClient(sender)

        client.sendMessage("group", 100, Message.text("hi"))
        client.sendMessage("private", 200, Message.text("yo"))
        client.sendLike(300, 5)

        assertEquals(listOf("send_msg", "send_msg", "send_like"), sender.actions.map { it.first })
        assertEquals("group", sender.actions[0].second.primitive("message_type"))
        assertEquals("100", sender.actions[0].second.primitive("group_id"))
        assertEquals("private", sender.actions[1].second.primitive("message_type"))
        assertEquals("200", sender.actions[1].second.primitive("user_id"))
        assertEquals("300", sender.actions[2].second.primitive("user_id"))
        assertEquals("5", sender.actions[2].second.primitive("times"))
    }

    @Test
    fun `forward message decodes node message segment`() = runBlocking {
        val client = OneBotBotClient(QueueSender(
            """
            {"status":"ok","data":{"message":[{"type":"node","data":{"user_id":"1","nickname":"n","content":[{"type":"text","data":{"text":"x"}}]}}]}}
            """.trimIndent()
        ))

        val message = client.getForwardMessage("id")?.message
        val node = assertInstanceOf(MessageSegment.Node::class.java, message?.segments?.single())
        assertEquals(1L, node.userId)
        assertEquals("n", node.nickname)
        assertEquals(Message.text("x"), node.content)
    }

    private inner class QueueSender(vararg responseJson: String) : OneBotActionSender {
        private val responses = ArrayDeque(responseJson.toList())
        override suspend fun sendAction(action: OneBotAction<*>): JsonElement =
            json.parseToJsonElement(responses.removeFirst())
    }

    private class RecordingSender : OneBotActionSender {
        val actions: MutableList<Pair<String, JsonObject>> = mutableListOf()
        override suspend fun sendAction(action: OneBotAction<*>): JsonElement {
            actions += action.action to action.params()
            return JsonObject(mapOf("status" to JsonPrimitive("ok")))
        }
    }

    private fun JsonObject.primitive(key: String): String? =
        (this[key] as? JsonPrimitive)?.content
}
