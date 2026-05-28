package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 验证 [OneBotBotClient.getGroupList] / [OneBotBotClient.getGroupList] 的 JSON 解析。
 *
 * 不连真实 WS：用 [FakeSender] 把上行 JSON 直接喂回，覆盖 ok / 失败 / 数据非数组三种情况。
 */
class OneBotBotClientGroupListTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `getGroupList 正常解析`() = runBlocking {
        val resp = """
            {
              "status": "ok",
              "retcode": 0,
              "data": [
                {"group_id": 111, "group_name": "群A", "member_count": 30, "max_member_count": 200},
                {"group_id": 222, "group_name": "群B", "member_count": 5,  "max_member_count": 100}
              ]
            }
        """.trimIndent()
        val client = OneBotBotClient(FakeSender(resp))

        val groups = client.getGroupList()
        assertEquals(2, groups.size)
        assertEquals(111L, groups[0].groupId)
        assertEquals("群A", groups[0].groupName)
        assertEquals(30, groups[0].memberCount)
        assertEquals(200, groups[0].maxMemberCount)
        assertEquals(222L, groups[1].groupId)
    }

    @Test
    fun `getGroupList 失败 status 返回空列表`() = runBlocking {
        val resp = """
            {"status": "failed", "retcode": 1, "wording": "无权限"}
        """.trimIndent()
        val client = OneBotBotClient(FakeSender(resp))
        val groups = client.getGroupList()
        assertTrue(groups.isEmpty())
    }

    @Test
    fun `getGroupList data 非数组返回空列表`() = runBlocking {
        val resp = """
            {"status": "ok", "retcode": 0, "data": null}
        """.trimIndent()
        val client = OneBotBotClient(FakeSender(resp))
        val groups = client.getGroupList()
        assertTrue(groups.isEmpty())
    }

    @Test
    fun `getGroupList 字段缺失填默认值`() = runBlocking {
        val resp = """
            {
              "status": "ok",
              "retcode": 0,
              "data": [
                {"group_id": 333}
              ]
            }
        """.trimIndent()
        val client = OneBotBotClient(FakeSender(resp))
        val groups = client.getGroupList()
        assertEquals(1, groups.size)
        assertEquals(333L, groups[0].groupId)
        assertEquals("", groups[0].groupName)
        assertEquals(0, groups[0].memberCount)
        assertEquals(0, groups[0].maxMemberCount)
    }

    /** 静态 sender，把构造时给的 JSON 字符串作为 sendAction 的响应。 */
    private inner class FakeSender(private val responseJson: String) : OneBotActionSender {
        override suspend fun sendAction(action: OneBotAction<*>): JsonElement =
            json.parseToJsonElement(responseJson)
    }
}
