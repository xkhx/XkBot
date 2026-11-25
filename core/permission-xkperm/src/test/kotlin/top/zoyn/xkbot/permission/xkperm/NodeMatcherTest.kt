package top.zoyn.xkbot.permission.xkperm

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 节点匹配与校验。 */
class NodeMatcherTest {

    @Test
    fun `合法节点`() {
        listOf("*", "a", "a.b", "a.b.c", "a-b_c", "a1.b2.*", "fun.*").forEach {
            assertTrue(NodeMatcher.isValid(it), "应合法：$it")
        }
    }

    @Test
    fun `非法节点`() {
        listOf("", " ", "a..b", "a.*.b", "*.a", "权限", "a.权限", ".a", "a.", "a b", "*.*").forEach {
            assertFalse(NodeMatcher.isValid(it), "应非法：$it")
        }
    }

    @Test
    fun `具体度`() {
        assertEquals(Int.MAX_VALUE, NodeMatcher.specificity("a.b.c"))
        assertEquals(0, NodeMatcher.specificity("*"))
        assertEquals(1, NodeMatcher.specificity("a.*"))
        assertEquals(2, NodeMatcher.specificity("a.b.*"))
    }

    @Test
    fun `前缀通配的边界`() {
        assertTrue(NodeMatcher.matches("a.b.*", "a.b"))
        assertTrue(NodeMatcher.matches("a.b.*", "a.b.c"))
        assertTrue(NodeMatcher.matches("a.b.*", "a.b.c.d"))
        assertFalse(NodeMatcher.matches("a.b.*", "a.bc"))
        assertFalse(NodeMatcher.matches("a.b.*", "a"))
        assertTrue(NodeMatcher.matches("*", "anything.at.all"))
        assertFalse(NodeMatcher.matches("a.b", "a.b.c"))
    }

    @Test
    fun `归一化大小写与空白`() {
        assertEquals("fun.dice", NodeMatcher.normalize("  Fun.Dice  "))
        assertTrue(NodeMatcher.matches("FUN.DICE", "fun.dice"))
    }
}

/** 继承图：距离、路径、环检测。 */
class InheritanceGraphTest {

    private fun parents(map: Map<String, List<String>>): (String) -> List<String> =
        { name -> map[name].orEmpty() }

    @Test
    fun `自继承与两节点环都被识别`() {
        assertTrue(InheritanceGraph.hasCycle("a") { listOf("a") })
        assertTrue(InheritanceGraph.hasCycle("a", parents(mapOf("a" to listOf("b"), "b" to listOf("a")))))
        assertTrue(
            InheritanceGraph.hasCycle(
                "a",
                parents(mapOf("a" to listOf("b"), "b" to listOf("c"), "c" to listOf("a"))),
            ),
        )
        assertFalse(InheritanceGraph.hasCycle("a", parents(mapOf("a" to listOf("b"), "b" to emptyList()))))
    }

    @Test
    fun `菱形继承中同一组只出现一次且取最短距离`() {
        val closure = InheritanceGraph.distances(
            InheritanceGraph.seeds(listOf("a")),
            parents(mapOf("a" to listOf("b", "c"), "b" to listOf("d"), "c" to listOf("d"))),
        )
        assertEquals(0, closure["a"]?.distance)
        assertEquals(1, closure["b"]?.distance)
        assertEquals(2, closure["d"]?.distance)
        assertEquals(listOf("a", "b", "d"), closure["d"]?.via)
    }

    @Test
    fun `种子自带初始距离`() {
        val closure = InheritanceGraph.distances(
            mapOf("qq.owner" to InheritanceGraph.Node(0, listOf("qq.owner"))),
            parents(mapOf("qq.owner" to listOf("custom"))),
        )
        assertEquals(1, closure["custom"]?.distance)
        assertEquals(listOf("qq.owner", "custom"), closure["custom"]?.via)
    }
}
