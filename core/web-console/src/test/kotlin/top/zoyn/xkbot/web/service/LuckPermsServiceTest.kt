package top.zoyn.xkbot.web.service

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
}
