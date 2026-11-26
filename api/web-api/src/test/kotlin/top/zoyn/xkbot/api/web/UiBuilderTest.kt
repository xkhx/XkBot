package top.zoyn.xkbot.api.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class UiBuilderTest {

    private class Capture : WebUi {
        val pages = mutableListOf<WebPage>()
        val widgets = mutableListOf<WebWidget>()
        override val available: Boolean = true
        override fun page(page: WebPage): AutoCloseable { pages += page; return AutoCloseable { } }
        override fun widget(widget: WebWidget): AutoCloseable { widgets += widget; return AutoCloseable { } }
        override fun dataSource(name: String, minRole: WebRole, handler: WebDataHandler) = AutoCloseable { }
        override fun action(name: String, minRole: WebRole, audit: Boolean, handler: WebActionHandler) = AutoCloseable { }
        override fun publish(topic: String, payload: Any?) = Unit
        override fun asset(name: String): String? = if (name == "editor") "editor-abc123.js" else null
    }

    @Test
    fun `多个顶层节点包成 stack 单个节点直接作为 layout`() {
        val web = Capture()
        val tracked = mutableListOf<AutoCloseable>()
        WebUiBuilder(web) { tracked += it }.apply {
            page("a", title = "A") {
                source("ranking", query = mapOf("limit" to "10"), topics = listOf("updated"))
                grid(columns = "2:1") {
                    stat("今日", bind = "summary.today", unit = "人", hintBind = "summary.hint")
                    card("排行") {
                        headerAction("refresh", "刷新")
                        table(bind = "ranking.items", search = listOf("name"), pageSize = 8) {
                            column("name", "昵称")
                            rowAction("reset", "清零", tone = ActionTone.DANGER, typeToConfirm = "{row.qq}")
                        }
                    }
                }
                form("save", submitLabel = "保存") {
                    text("name", "名称", required = true)
                    select("mode", "模式", "a", "b")
                    switch("on", "启用", default = true)
                }
            }
            page("b", title = "B") { markdown("hello") }
        }
        assertEquals(2, tracked.size)
        val a = web.pages[0] as WebPage.Schema
        val root = a.layout as UiNode.Stack
        assertEquals(listOf("grid", "form"), root.children.map { it.type })
        val grid = root.children[0] as UiNode.Grid
        assertEquals(GridColumns.RATIO_2_1, grid.columns)
        val card = grid.children[1] as UiNode.Card
        assertEquals("refresh", (card.actions.single() as ActionRef).action)
        val table = card.children.single() as UiNode.Table
        assertTrue(table.searchable)
        assertEquals(listOf("name"), table.searchKeys)
        assertEquals(listOf("summary", "ranking"), a.layout.boundSources())
        assertEquals("ranking", a.sources.single().name)
        assertEquals("markdown", (web.pages[1] as WebPage.Schema).layout.type)
    }

    @Test
    fun `customPage 按产物清单取入口`() {
        val web = Capture()
        WebUiBuilder(web).customPage("editor", title = "编辑器", minRole = WebRole.ADMIN) { entryAsset("editor") }
        val p = web.pages.single() as WebPage.Custom
        assertEquals("editor-abc123.js", p.entry)
        assertEquals(Isolation.SHADOW, p.isolation)
        assertThrows<IllegalStateException> {
            WebUiBuilder(web).customPage("x", title = "X") { entryAsset("missing") }
        }
    }

    @Test
    fun `参数校验`() {
        assertThrows<IllegalArgumentException> { GridColumns.of(5) }
        assertThrows<IllegalArgumentException> { GridColumns.of("3:1") }
        assertEquals(GridColumns.of(3), GridColumns.of("3"))
        assertThrows<IllegalArgumentException> { UiBuilder().apply { form("x") {} } }
        assertThrows<IllegalArgumentException> { UiBuilder().apply { badge() } }
        assertThrows<IllegalArgumentException> {
            UiBuilder().apply { form("x") { field("m", "M", kind = FieldKind.SELECT) } }
        }
    }

    @Test
    fun `名称与角色规则`() {
        assertTrue(WebNames.isValidPageId("dash-board1"))
        assertFalse(WebNames.isValidPageId("_about"))
        assertFalse(WebNames.isValidPageId("Dash"))
        assertFalse(WebNames.isValidPageId("a".repeat(33)))
        assertTrue(WebNames.isValidHandlerName("ranking.top"))
        assertFalse(WebNames.isValidHandlerName("a..b"))
        assertFalse(WebNames.isValidHandlerName("a/b"))
        assertTrue(WebNames.isValidTopic("ranking.changed"))
        assertFalse(WebNames.isValidTopic("a.*"))
        assertTrue(WebRole.SUPERADMIN.satisfies(WebRole.ADMIN))
        assertFalse(WebRole.USER.satisfies(WebRole.ADMIN))
        assertEquals(WebRole.ADMIN, WebRole.fromWire("Admin"))
        assertEquals(22, UiNode.TYPES.size)
    }

    @Test
    fun `表格列支持弱化 截断 徽标三种展示方式`() {
        val web = Capture()
        WebUiBuilder(web) { }.apply {
            page("cols", title = "列") {
                table(bind = "jobs.items") {
                    column("name", "名称")
                    mutedColumn("at", "时间", format = ValueFormat.RELATIVE)
                    ellipsisColumn("prompt", "提示词")
                    badgeColumn("status", "状态", tones = mapOf("成功" to Tone.OK, "失败" to Tone.DANGER))
                }
            }
        }
        val cols = (web.pages.single() as WebPage.Schema).layout.let { (it as UiNode.Table).columns }
        assertEquals(4, cols.size)
        assertFalse(cols[0].muted || cols[0].ellipsis || cols[0].badge, "普通列不应带展示标记")
        assertTrue(cols[1].muted)
        assertEquals(ValueFormat.RELATIVE, cols[1].format)
        assertTrue(cols[2].ellipsis)
        assertTrue(cols[3].badge)
        assertEquals(Tone.OK, cols[3].tones["成功"])
        assertEquals(Tone.DANGER, cols[3].tones["失败"])
    }

    @Test
    fun `旧四参 TableColumn 构造仍可用且新字段取默认值`() {
        // 模拟老插件按旧参数表直接构造（二进制签名兼容）
        val legacy = TableColumn("k", "标签", ValueFormat.QQ, Align.RIGHT)
        assertEquals("k", legacy.key)
        assertEquals(ValueFormat.QQ, legacy.format)
        assertEquals(Align.RIGHT, legacy.align)
        assertFalse(legacy.muted)
        assertFalse(legacy.ellipsis)
        assertFalse(legacy.badge)
        assertTrue(legacy.tones.isEmpty())
    }

    @Test
    fun `table 旧参数表重载仍可调用`() {
        val web = Capture()
        WebUiBuilder(web) { }.apply {
            page("legacy", title = "旧") {
                @Suppress("DEPRECATION")
                table(bind = "rows.items", rowKey = "id", searchable = true, pageSize = 5) {
                    column("id", "ID")
                }
            }
        }
        val t = (web.pages.single() as WebPage.Schema).layout as UiNode.Table
        assertEquals("rows.items", t.bind)
        assertEquals("id", t.rowKey)
        assertTrue(t.searchable)
        assertEquals(5, t.pageSize)
        assertFalse(t.selectable, "旧重载不应开启多选")
        assertEquals(null, t.server)
    }

    @Test
    fun `form initial 回填与 password 字段`() {
        val node = UiBuilder().form("provider.save", submitLabel = "保存", initial = "provider.data") {
            text("name", "名称", required = true)
            password("apiKey", "API Key")
            password("token", "令牌", required = true, help = "必填")
        } as UiNode.Form
        assertEquals("provider.data", node.initial)
        val (_, key, token) = node.fields
        assertEquals(FieldKind.PASSWORD, key.kind)
        assertEquals("password", key.kind.wire)
        assertEquals("留空则不修改", key.help)
        assertEquals("必填", token.help)
        assertEquals(listOf("provider"), node.boundSources())

        val plain = UiBuilder().form("save") { text("a", "A") } as UiNode.Form
        assertEquals(null, plain.initial)
        assertEquals(emptyList<String>(), plain.boundSources())
        assertThrows<IllegalArgumentException> { UiBuilder().form("x", initial = " ") { text("a", "A") } }
    }
}
