package top.zoyn.xkbot.web.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AuditLogServiceTest {

    @Test
    fun `record 后 snapshot 按时间倒序返回`() {
        val svc = AuditLogService(capacity = 100)
        svc.record("web", "plugin.load", "echo", true, "ok")
        Thread.sleep(2)
        svc.record("web", "plugin.unload", "echo", true, "ok")
        Thread.sleep(2)
        svc.record("web", "plugin.reload", "echo", true, "ok")

        val list = svc.snapshot()
        assertEquals(3, list.size)
        // 倒序：最新的在前
        assertEquals("plugin.reload", list[0].type)
        assertEquals("plugin.unload", list[1].type)
        assertEquals("plugin.load", list[2].type)
        // id 单调递增
        assertTrue(list[0].id > list[1].id)
        assertTrue(list[1].id > list[2].id)
    }

    @Test
    fun `环形缓冲区超过 capacity 后丢弃最旧`() {
        val svc = AuditLogService(capacity = 3)
        repeat(5) { i -> svc.record("web", "test.$i", "t$i", true) }
        val list = svc.snapshot()
        assertEquals(3, list.size)
        // 保留的是最新 3 条 (test.4 / test.3 / test.2)，倒序
        assertEquals("test.4", list[0].type)
        assertEquals("test.3", list[1].type)
        assertEquals("test.2", list[2].type)
    }

    @Test
    fun `typePrefix 过滤生效`() {
        val svc = AuditLogService()
        svc.record("web", "plugin.load", "echo", true)
        svc.record("web", "plugin.reload", "echo", true)
        svc.record("web", "bot.reconnect", "ws://x", true)
        svc.record("system", "framework.start", "v1", true)

        val plugins = svc.snapshot(typePrefix = "plugin.")
        assertEquals(2, plugins.size)
        assertTrue(plugins.all { it.type.startsWith("plugin.") })

        val all = svc.snapshot()
        assertEquals(4, all.size)
    }

    @Test
    fun `query 在 target 与 message 上做大小写不敏感匹配`() {
        val svc = AuditLogService()
        svc.record("web", "plugin.load", "MyPlugin", true, "已加载")
        svc.record("web", "plugin.load", "another", true, "MyPlugin 是依赖")
        svc.record("web", "plugin.load", "third", true, "无关")

        // target 匹配
        val q1 = svc.snapshot(query = "myplugin")
        assertEquals(2, q1.size, "应同时匹配 target 与 message 中的 MyPlugin")

        val q2 = svc.snapshot(query = "无关")
        assertEquals(1, q2.size)

        val q3 = svc.snapshot(query = "不存在")
        assertEquals(0, q3.size)
    }

    @Test
    fun `limit 限制返回条数`() {
        val svc = AuditLogService()
        repeat(10) { i -> svc.record("web", "x", "t$i", true) }
        assertEquals(3, svc.snapshot(limit = 3).size)
        // 0 / 负数视为 capacity
        assertEquals(10, svc.snapshot(limit = 0).size)
        assertEquals(10, svc.snapshot(limit = -1).size)
    }

    @Test
    fun `失败记录的 ok 字段保留 false`() {
        val svc = AuditLogService()
        svc.record("web", "plugin.load", "broken", false, "依赖缺失")
        val list = svc.snapshot()
        assertFalse(list[0].ok)
        assertEquals("依赖缺失", list[0].message)
    }
}
