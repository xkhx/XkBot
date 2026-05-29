package top.zoyn.xkbot.core.message

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.message.Message

class RecentMessageCacheTest {

    @AfterEach
    fun cleanup() {
        RecentMessageCache.clear()
    }

    @Test
    fun `put 后 get 返回原内容`() {
        val msg = Message.text("hello")
        RecentMessageCache.put("m1", msg)
        assertEquals(msg, RecentMessageCache.get("m1"))
    }

    @Test
    fun `get 不存在的 messageId 返回 null`() {
        assertNull(RecentMessageCache.get("not-exist"))
    }

    @Test
    fun `空 messageId 不入缓存且 get 返回 null`() {
        val msg = Message.text("x")
        RecentMessageCache.put("", msg)
        assertNull(RecentMessageCache.get(""))
    }

    @Test
    fun `clear 清空缓存`() {
        RecentMessageCache.put("a", Message.text("x"))
        RecentMessageCache.put("b", Message.text("y"))
        RecentMessageCache.clear()
        assertNull(RecentMessageCache.get("a"))
        assertNull(RecentMessageCache.get("b"))
    }

    @Test
    fun `重复 put 同一 messageId 覆盖旧值`() {
        RecentMessageCache.put("k", Message.text("v1"))
        RecentMessageCache.put("k", Message.text("v2"))
        assertEquals(Message.text("v2"), RecentMessageCache.get("k"))
    }
}
