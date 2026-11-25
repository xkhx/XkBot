package top.zoyn.xkbot.web.plugin

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.web.Tone
import top.zoyn.xkbot.api.web.UiNode
import top.zoyn.xkbot.api.web.WebRole
import top.zoyn.xkbot.api.web.WebUi
import top.zoyn.xkbot.api.web.WebUiBuilder
import top.zoyn.xkbot.api.web.WebPage
import top.zoyn.xkbot.api.web.WebWidget
import top.zoyn.xkbot.api.web.ValueFormat

/**
 * 表格列新特性（弱化 / 截断 / 徽标）的 schema 序列化。
 *
 * 重点保证：未启用新特性的列，输出与旧版逐字段一致（不新增任何键）。
 */
class TableColumnSchemaTest {

    private class Capture : WebUi {
        val pages = mutableListOf<WebPage>()
        override val available: Boolean = true
        override fun page(page: WebPage): AutoCloseable { pages += page; return AutoCloseable { } }
        override fun widget(widget: WebWidget): AutoCloseable = AutoCloseable { }
        override fun dataSource(name: String, minRole: WebRole, handler: top.zoyn.xkbot.api.web.WebDataHandler) = AutoCloseable { }
        override fun action(name: String, minRole: WebRole, audit: Boolean, handler: top.zoyn.xkbot.api.web.WebActionHandler) = AutoCloseable { }
        override fun publish(topic: String, payload: Any?) = Unit
        override fun asset(name: String): String? = null
    }

    private fun layoutOf(block: top.zoyn.xkbot.api.web.TableBuilder.() -> Unit): UiNode.Table {
        val web = Capture()
        WebUiBuilder(web) { }.apply {
            page("t", title = "T") {
                table(bind = "rows.items", block = block)
            }
        }
        return (web.pages.single() as WebPage.Schema).layout as UiNode.Table
    }

    private fun columnsJson(node: UiNode.Table) =
        SchemaJson.page("p", "T", node, emptyList())["layout"]!!.jsonObject["columns"]!!.jsonArray

    @Test
    fun `普通列不输出新字段 与旧版字节一致`() {
        val node = layoutOf { column("name", "名称", format = ValueFormat.QQ, align = top.zoyn.xkbot.api.web.Align.RIGHT) }
        val col = columnsJson(node).single().jsonObject
        assertEquals(setOf("key", "label", "format", "align"), col.keys)
        assertNull(col["muted"])
        assertNull(col["ellipsis"])
        assertNull(col["badge"])
        assertNull(col["tones"])
    }

    @Test
    fun `弱化列与截断列输出对应标记`() {
        val node = layoutOf {
            mutedColumn("at", "时间", format = ValueFormat.RELATIVE)
            ellipsisColumn("prompt", "提示词")
        }
        val cols = columnsJson(node).map { it.jsonObject }
        assertEquals(true, cols[0]["muted"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(true, cols[1]["ellipsis"]!!.jsonPrimitive.content.toBoolean())
        assertNull(cols[0]["badge"])
    }

    @Test
    fun `徽标列输出 badge 与色调映射`() {
        val node = layoutOf {
            badgeColumn("status", "状态", tones = mapOf("成功" to Tone.OK, "失败" to Tone.DANGER))
        }
        val col = columnsJson(node).single().jsonObject
        assertEquals(true, col["badge"]!!.jsonPrimitive.content.toBoolean())
        val tones = col["tones"]!!.jsonObject
        assertEquals("ok", tones["成功"]!!.jsonPrimitive.content)
        assertEquals("danger", tones["失败"]!!.jsonPrimitive.content)
    }

    @Test
    fun `徽标列为空映射时不输出 tones`() {
        val node = layoutOf { badgeColumn("status", "状态") }
        val col = columnsJson(node).single().jsonObject
        assertEquals(true, col["badge"]!!.jsonPrimitive.content.toBoolean())
        assertNull(col["tones"])
    }

    @Test
    fun `混合列互不影响`() {
        val node = layoutOf {
            column("id", "ID")
            mutedColumn("at", "时间", format = ValueFormat.RELATIVE)
            ellipsisColumn("prompt", "提示词")
            badgeColumn("status", "状态", tones = mapOf("成功" to Tone.OK))
        }
        val cols = columnsJson(node).map { it.jsonObject }
        assertEquals(4, cols.size)
        assertFalse(cols[0].containsKey("muted"))
        assertTrue(cols[1].containsKey("muted"))
        assertTrue(cols[2].containsKey("ellipsis"))
        assertTrue(cols[3].containsKey("badge"))
    }
}
