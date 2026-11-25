package top.zoyn.xkbot.permission.xkperm

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.permission.GroupRole
import top.zoyn.xkbot.api.permission.PermissionGroup
import top.zoyn.xkbot.api.permission.ResolveLayer
import top.zoyn.xkbot.api.permission.Tristate

/**
 * 判定算法用例（对照 docs/XKPERM-PLAN.md §12.1）。
 *
 * 记号：用户 U = 10001，群 A = 123，群 B = 456，私聊 gid = null。
 */
class ResolverTest {

    private val now = 1_000_000L
    private val u = 10001L
    private val groupA = 123L
    private val groupB = 456L

    // ---------------- 数据构造助手 ----------------

    private fun n(node: String, value: Boolean, scope: Long = 0L, expiresAt: Long? = null) =
        NodeRow(node, value, scope, expiresAt)

    private fun p(group: String, scope: Long = 0L, expiresAt: Long? = null) =
        ParentRow(group, scope, expiresAt)

    private fun g(name: String, weight: Int = 0) = PermissionGroup(name, name, weight, builtin = false)

    private fun snap(
        groups: Map<String, PermissionGroup> = emptyMap(),
        userNodes: Map<Long, List<NodeRow>> = emptyMap(),
        groupNodes: Map<String, List<NodeRow>> = emptyMap(),
        userParents: Map<Long, List<ParentRow>> = emptyMap(),
        groupParents: Map<String, List<ParentRow>> = emptyMap(),
    ) = Snapshot(groups, userNodes, groupNodes, userParents, groupParents)

    private fun check(
        snapshot: Snapshot,
        node: String,
        gid: Long? = null,
        role: GroupRole = GroupRole.UNKNOWN,
        superusers: Set<Long> = emptySet(),
    ): Tristate = Resolver.check(snapshot, superusers, u, gid, role, node, now)

    // ---------------- §12.1 ----------------

    @Test
    fun `1 超级管理员恒为 TRUE`() {
        val s = snap(userNodes = mapOf(u to listOf(n("x", false))))
        assertEquals(Tristate.TRUE, check(s, "x", groupA, superusers = setOf(u)))
    }

    @Test
    fun `2 空数据 UNDEFINED`() {
        assertEquals(Tristate.UNDEFINED, check(snap(), "x"))
    }

    @Test
    fun `3 用户自身节点压过 default`() {
        val s = snap(
            userNodes = mapOf(u to listOf(n("a.b", false))),
            groupNodes = mapOf("default" to listOf(n("a.b", true))),
        )
        assertEquals(Tristate.FALSE, check(s, "a.b"))
    }

    @Test
    fun `4 层次先于具体度`() {
        val s = snap(
            userNodes = mapOf(u to listOf(n("fun.*", false))),
            groupNodes = mapOf("default" to listOf(n("fun.dice", true))),
        )
        assertEquals(Tristate.FALSE, check(s, "fun.dice"))
    }

    @Test
    fun `5 用户本群节点先于全局`() {
        val s = snap(userNodes = mapOf(u to listOf(n("x", true, groupA), n("x", false))))
        assertEquals(Tristate.TRUE, check(s, "x", groupA))
        assertEquals(Tristate.FALSE, check(s, "x", groupB))
        assertEquals(Tristate.FALSE, check(s, "x", null))
    }

    @Test
    fun `6 default 的本群节点先于全局`() {
        val s = snap(
            groupNodes = mapOf("default" to listOf(n("fun.*", false, groupA), n("fun.dice", true))),
        )
        assertEquals(Tristate.FALSE, check(s, "fun.dice", groupA))
        assertEquals(Tristate.TRUE, check(s, "fun.dice", groupB))
    }

    @Test
    fun `7 同一持有者内具体度决定`() {
        val s = snap(userNodes = mapOf(u to listOf(n("fun.*", false), n("fun.dice", true))))
        assertEquals(Tristate.TRUE, check(s, "fun.dice"))
        assertEquals(Tristate.FALSE, check(s, "fun.roll"))
    }

    @Test
    fun `8 通配层次与更具体否定`() {
        val s = snap(groupNodes = mapOf("default" to listOf(n("*", true), n("a.*", false))))
        assertEquals(Tristate.FALSE, check(s, "a.x"))
        assertEquals(Tristate.TRUE, check(s, "b.x"))
    }

    @Test
    fun `9 前缀通配匹配自身与后代但不匹配同前缀`() {
        val s = snap(groupNodes = mapOf("default" to listOf(n("a.b.*", true))))
        assertEquals(Tristate.TRUE, check(s, "a.b"))
        assertEquals(Tristate.TRUE, check(s, "a.b.c.d"))
        assertEquals(Tristate.UNDEFINED, check(s, "a.bc"))
    }

    private fun vipBase(): Snapshot = snap(
        groups = mapOf("vip" to g("vip"), "base" to g("base")),
        groupNodes = mapOf(
            "vip" to listOf(n("fun.*", false)),
            "base" to listOf(n("fun.dice", true)),
        ),
        userParents = mapOf(u to listOf(p("vip"))),
        groupParents = mapOf("vip" to listOf(p("base"))),
    )

    @Test
    fun `10 继承距离近优先`() {
        assertEquals(Tristate.FALSE, check(vipBase(), "fun.dice"))
    }

    @Test
    fun `11 同距离时组权重高者优先`() {
        val s = snap(
            groups = mapOf("g1" to g("g1", 10), "g2" to g("g2", 1)),
            groupNodes = mapOf("g1" to listOf(n("x", true)), "g2" to listOf(n("x", false))),
            userParents = mapOf(u to listOf(p("g1"), p("g2"))),
        )
        assertEquals(Tristate.TRUE, check(s, "x"))
    }

    @Test
    fun `12 权重相同且值冲突时 FALSE 胜`() {
        val s = snap(
            groups = mapOf("g1" to g("g1", 5), "g2" to g("g2", 5)),
            groupNodes = mapOf("g1" to listOf(n("x", true)), "g2" to listOf(n("x", false))),
            userParents = mapOf(u to listOf(p("g1"), p("g2"))),
        )
        assertEquals(Tristate.FALSE, check(s, "x"))
    }

    @Test
    fun `13 群主身份距离 0 压过管理员的 1`() {
        val s = snap(
            groupNodes = mapOf(
                Resolver.BUILTIN_OWNER to listOf(n("x", false)),
                Resolver.BUILTIN_ADMIN to listOf(n("x", true)),
            ),
        )
        assertEquals(Tristate.FALSE, check(s, "x", groupA, GroupRole.OWNER))
    }

    @Test
    fun `14 身份展开让群主也享有管理员节点`() {
        val s = snap(groupNodes = mapOf(Resolver.BUILTIN_ADMIN to listOf(n("y", true))))
        assertEquals(Tristate.TRUE, check(s, "y", groupA, GroupRole.OWNER))
    }

    @Test
    fun `15 身份未知按成员处理 私聊不展开身份`() {
        val s = snap(groupNodes = mapOf(Resolver.BUILTIN_MEMBER to listOf(n("x", true))))
        assertEquals(Tristate.TRUE, check(s, "x", groupA, GroupRole.UNKNOWN))
        assertEquals(Tristate.UNDEFINED, check(s, "x", null, GroupRole.MEMBER))
    }

    @Test
    fun `16 身份组可带群作用域`() {
        val s = snap(groupNodes = mapOf(Resolver.BUILTIN_ADMIN to listOf(n("x", true, groupA))))
        assertEquals(Tristate.TRUE, check(s, "x", groupA, GroupRole.ADMIN))
        assertEquals(Tristate.UNDEFINED, check(s, "x", groupB, GroupRole.ADMIN))
    }

    @Test
    fun `17 本群加入的组只看本群`() {
        val s = snap(
            groups = mapOf("vip" to g("vip")),
            groupNodes = mapOf("vip" to listOf(n("x", true))),
            userParents = mapOf(u to listOf(p("vip", groupA))),
        )
        assertEquals(Tristate.TRUE, check(s, "x", groupA))
        assertEquals(Tristate.UNDEFINED, check(s, "x", groupB))
    }

    @Test
    fun `18 自定义组先于身份组`() {
        val s = snap(
            groups = mapOf("muted" to g("muted")),
            groupNodes = mapOf(
                "muted" to listOf(n("fun.*", false)),
                Resolver.BUILTIN_OWNER to listOf(n("fun.*", true)),
            ),
            userParents = mapOf(u to listOf(p("muted"))),
        )
        assertEquals(Tristate.FALSE, check(s, "fun.x", groupA, GroupRole.OWNER))
    }

    @Test
    fun `19 过期节点不参与判定`() {
        val s = snap(
            userNodes = mapOf(u to listOf(n("x", true, expiresAt = now - 1))),
            groupNodes = mapOf("default" to listOf(n("x", false))),
        )
        assertEquals(Tristate.FALSE, check(s, "x"))
    }

    @Test
    fun `20 过期的组关系不参与判定`() {
        val s = snap(
            groups = mapOf("vip" to g("vip")),
            groupNodes = mapOf("vip" to listOf(n("x", true))),
            userParents = mapOf(u to listOf(p("vip", expiresAt = now - 1))),
        )
        assertEquals(Tristate.UNDEFINED, check(s, "x"))
    }

    @Test
    fun `21 写入大小写混用的节点仍可命中`() {
        val s = snap(groupNodes = mapOf("default" to listOf(n("Fun.Dice", true))))
        assertEquals(Tristate.TRUE, check(s, "fun.dice"))
    }

    @Test
    fun `22 explain 给出层次、路径与候选`() {
        val trace = Resolver.explain(vipBase(), emptySet(), u, null, GroupRole.UNKNOWN, "fun.dice", now)
        assertEquals(Tristate.FALSE, trace.result)
        assertEquals(ResolveLayer.GROUP_GLOBAL, trace.decidedBy?.layer)
        assertEquals(listOf("vip"), trace.decidedBy?.via)
        assertTrue(trace.candidates.size >= 2, "候选里应同时包含 vip 与 base")
        assertTrue(trace.candidates.any { it.holder == top.zoyn.xkbot.api.permission.Holder.Group("base") })
    }

    /**
     * 设计语义的显式回归（评审时点出的组合）：
     * **「按人一刀切」强于「按组在本群限制」** —— 用户自身节点（L2）压过其所在组在本群的节点（L3）。
     *
     * 这与「本群先于全局」不冲突：后者只作用于同一持有者层内部。
     */
    @Test
    fun `用户自身的全局节点压过所在组在本群的限制`() {
        val s = snap(
            groups = mapOf("muted" to g("muted")),
            userNodes = mapOf(u to listOf(n("x", true))),
            groupNodes = mapOf("muted" to listOf(n("x", false, groupA))),
            userParents = mapOf(u to listOf(p("muted"))),
        )
        assertEquals(Tristate.TRUE, check(s, "x", groupA), "L2 用户全局 true 应压过 L3 组在本群的 false")
    }
}
