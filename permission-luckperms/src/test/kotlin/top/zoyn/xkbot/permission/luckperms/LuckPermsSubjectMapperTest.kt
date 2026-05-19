package top.zoyn.xkbot.permission.luckperms

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import top.zoyn.xkbot.api.permission.UserSubject

/**
 * C-2：[LuckPermsSubjectMapper.contextsOf] 派生策略。
 *
 * 关键点：
 * - base 已经包含 `qq-group` 时不被 subject 覆盖（用户显式 ctx 取胜）。
 * - base 没有 `qq-group` 但 subject 是 [GroupMemberSubject] 时自动补一条。
 * - [UserSubject] 不动 base。
 * - 其它 key（bot / channel）由调用方自行写入 base，mapper 原样透传。
 */
class LuckPermsSubjectMapperTest {

    private val mapper = LuckPermsSubjectMapper()

    @Test
    fun `user subject keeps base context unchanged`() {
        val base = ContextSet.EMPTY.with("bot", "100").with("channel", "private")
        val out = mapper.contextsOf(UserSubject(1L), base)
        assertEquals(base.entries, out.entries)
    }

    @Test
    fun `group member subject auto-adds qq-group when missing`() {
        val base = ContextSet.EMPTY.with("bot", "100").with("channel", "group")
        val out = mapper.contextsOf(GroupMemberSubject(groupId = 12345L, userId = 1L), base)
        val map = out.toMap()
        assertEquals("100", map["bot"])
        assertEquals("group", map["channel"])
        assertEquals("12345", map["qq-group"], "subject 自带 group 时应自动补 qq-group")
    }

    @Test
    fun `group member subject respects explicit qq-group from base`() {
        // 调用方（如 MessageCommandSource）已写入 qq-group，subject 不应覆盖
        val base = ContextSet.EMPTY.with("qq-group", "99999").with("channel", "group")
        val out = mapper.contextsOf(GroupMemberSubject(groupId = 12345L, userId = 1L), base)
        assertEquals("99999", out.toMap()["qq-group"], "base 显式提供时不被 subject groupId 覆盖")
    }

    @Test
    fun `mapper passes through unknown keys`() {
        val base = ContextSet.EMPTY.with("custom", "value").with("dim", "world")
        val out = mapper.contextsOf(UserSubject(1L), base)
        val map = out.toMap()
        assertEquals("value", map["custom"])
        assertEquals("world", map["dim"])
    }

    @Test
    fun `empty base for group member yields just qq-group`() {
        val out = mapper.contextsOf(GroupMemberSubject(groupId = 7L, userId = 1L), ContextSet.EMPTY)
        assertTrue(out.entries.contains("qq-group" to "7"))
        assertEquals(1, out.entries.size)
    }
}
