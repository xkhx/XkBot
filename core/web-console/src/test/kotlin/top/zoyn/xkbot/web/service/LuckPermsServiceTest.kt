package top.zoyn.xkbot.web.service

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LuckPermsServiceTest {

    @Test
    fun `lambda 全 null 时 status 由 statusProvider 决定 写操作返回兜底失败`() = runBlocking {
        val service = LuckPermsService(
            statusProvider = { PermissionStatusDto(provider = "noop", available = false) },
        )
        assertEquals("noop", service.status().provider)
        assertFalse(service.status().available)
        assertEquals(emptyList<NodeRowDto>(), service.listUserNodes(123))
        assertEquals(emptyList<PermissionGroupDto>(), service.listGroups())
        assertEquals(emptyList<NodeRowDto>(), service.listGroupNodes("default"))

        val r1 = service.setUserNode(123, SetNodeRequest("any.node", "TRUE"))
        assertFalse(r1.ok)
        val r2 = service.setGroupNode("default", SetNodeRequest("any.node", "TRUE"))
        assertFalse(r2.ok)
    }

    @Test
    fun `lambda 注入后透传`() = runBlocking {
        val expectedNodes = listOf(NodeRowDto("xkbot.test", true, mapOf("k" to "v")))
        val service = LuckPermsService(
            statusProvider = { PermissionStatusDto(provider = "luckperms", available = true) },
            listUserNodesAction = { qq -> if (qq == 1L) expectedNodes else emptyList() },
            listGroupsAction = { listOf(PermissionGroupDto("default")) },
            listGroupNodesAction = { name ->
                if (name == "admin") expectedNodes else emptyList()
            },
            setUserNodeAction = { qq, req ->
                PermissionActionResult(true, "ok-user-$qq-${req.node}-${req.value}")
            },
            setGroupNodeAction = { group, req ->
                PermissionActionResult(true, "ok-group-$group-${req.node}-${req.value}")
            },
        )

        assertEquals(expectedNodes, service.listUserNodes(1L))
        assertEquals(emptyList<NodeRowDto>(), service.listUserNodes(2L))
        assertEquals(listOf(PermissionGroupDto("default")), service.listGroups())
        assertEquals(expectedNodes, service.listGroupNodes("admin"))

        val ur = service.setUserNode(1L, SetNodeRequest("a.b", "TRUE"))
        assertEquals("ok-user-1-a.b-TRUE", ur.message)
        val gr = service.setGroupNode("admin", SetNodeRequest("c.d", "FALSE"))
        assertEquals("ok-group-admin-c.d-FALSE", gr.message)
    }

    @Test
    fun `getUser 未接入 LP 时 primaryGroup 为 null 接入后透传`() = runBlocking {
        val noop = LuckPermsService(statusProvider = { PermissionStatusDto("noop", false) })
        assertEquals(PermissionUserDto(qq = 7L, primaryGroup = null), noop.getUser(7L))

        val lp = LuckPermsService(
            statusProvider = { PermissionStatusDto("luckperms", true) },
            getUserPrimaryGroupAction = { qq -> "g$qq" },
        )
        assertEquals(PermissionUserDto(qq = 7L, primaryGroup = "g7"), lp.getUser(7L))
    }

    @Test
    fun `NodeRowDto 序列化 有 expiry 时输出毫秒 永久节点输出 null`() {
        // 与 WebConsoleServer 的 ContentNegotiation 配置一致
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val temp = NodeRowDto("a.b", true, emptyMap(), expiry = 1_700_000_000_123L)
        val tempObj = json.parseToJsonElement(json.encodeToString(NodeRowDto.serializer(), temp)).jsonObject
        assertEquals(1_700_000_000_123L, tempObj["expiry"]!!.jsonPrimitive.long)
        assertEquals(temp, json.decodeFromString(NodeRowDto.serializer(), json.encodeToString(NodeRowDto.serializer(), temp)))

        val perm = NodeRowDto("a.b", true, emptyMap())
        val permObj = json.parseToJsonElement(json.encodeToString(NodeRowDto.serializer(), perm)).jsonObject
        assertEquals(JsonNull, permObj["expiry"])
        // 旧客户端 / 旧数据不带 expiry 也能解析
        assertNull(json.decodeFromString(NodeRowDto.serializer(), """{"key":"x","value":false,"contexts":{}}""").expiry)
    }
}
