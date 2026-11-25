package top.zoyn.xkbot.web.plugin

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import top.zoyn.xkbot.api.web.ActionResult
import top.zoyn.xkbot.api.web.FieldOption
import top.zoyn.xkbot.api.web.Isolation
import top.zoyn.xkbot.api.web.ServerTable
import top.zoyn.xkbot.api.web.UiNode
import top.zoyn.xkbot.api.web.WebPage
import top.zoyn.xkbot.api.web.WebRole
import top.zoyn.xkbot.api.web.WebUi
import top.zoyn.xkbot.api.web.WebUiBuilder
import top.zoyn.xkbot.api.web.WebWidget
import top.zoyn.xkbot.web.event.EventHub
import top.zoyn.xkbot.web.event.TopicFilter
import java.lang.ref.WeakReference
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path

class WebUiRegistryTest {

    private fun schemaPage(id: String, minRole: WebRole = WebRole.USER, navOrder: Int = 0) =
        WebPage.Schema(id, "页面 $id", UiNode.Text(text = "hi"), minRole = minRole, navOrder = navOrder)

    @Test
    fun `非法 id 与重复 id 立即失败并报出插件 id`() {
        val web = WebUiRegistry().bind("signin", "签到", "1.0.0", null)
        for (bad in listOf("_about", "Dash", "a b", "", "a".repeat(33), "x/y")) {
            val e = assertThrows<IllegalArgumentException>("id=$bad") { web.page(schemaPage(bad)) }
            assertTrue(e.message!!.contains("signin"), e.message)
        }
        web.page(schemaPage("dashboard"))
        val dup = assertThrows<IllegalArgumentException> { web.page(schemaPage("dashboard")) }
        assertTrue(dup.message!!.contains("signin") && dup.message!!.contains("重复"), dup.message)
        web.dataSource("summary") { 1 }
        assertThrows<IllegalArgumentException> { web.dataSource("summary") { 2 } }
        assertThrows<IllegalArgumentException> { web.action("a..b") { ActionResult.ok() } }
        assertThrows<IllegalArgumentException> { web.widget(WebWidget("_w", "W", UiNode.Text(text = "x"))) }
        // 页面与小组件 id 各自独立
        web.widget(WebWidget("dashboard", "W", UiNode.Text(text = "x")))
        assertThrows<IllegalArgumentException> { web.page(WebPage.Custom("ed", "E", entry = "../x.js")) }
    }

    @Test
    fun `rev 每次注册注销加一并发布 ui manifest changed`() = runBlocking {
        val hub = EventHub()
        val registry = WebUiRegistry(hub)
        val frames = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { hub.subscribe(TopicFilter.parse("ui.manifest.changed")).take(3).toList() }
        }
        while (hub.subscriberCount == 0) yield()
        val web = registry.bind("p", "P", "1.0", null)
        val page = web.page(schemaPage("a"))
        web.dataSource("x") { 1 } // 数据源不影响 rev
        assertEquals(1, registry.rev)
        val widget = web.widget(WebWidget("w", "W", UiNode.Text(text = "x")))
        assertEquals(2, registry.rev)
        page.close()
        page.close() // 重复关闭安全
        assertEquals(3, registry.rev)
        assertEquals(listOf(1L, 2L, 3L), frames.await().map { it.data.jsonObject["rev"]!!.jsonPrimitive.content.toLong() })
        assertEquals(1, registry.manifest(WebRole.USER, false).plugins.single().widgets.size)
        widget.close()
        assertTrue(registry.manifest(WebRole.USER, false).plugins.isEmpty(), "没有页面 / 小组件的插件不进 manifest")
    }

    @Test
    fun `门面关闭后条目消失 rev 递增 重新绑定后恢复`() {
        val registry = WebUiRegistry()
        val web = registry.bind("p", "P", "1.0", null) as PluginWebUi
        // 插件绕过 webUi {} 直接注册、未关闭的条目，在门面关闭时一并清理
        web.page(schemaPage("a"))
        web.action("go") { ActionResult.ok() }
        val before = registry.rev
        web.close()
        assertEquals(before + 1, registry.rev)
        assertNull(registry.plugin("p"))
        assertTrue(registry.manifest(WebRole.SUPERADMIN, false).plugins.isEmpty())
        assertEquals(0, registry.pageCount("p"))
        assertFalse(web.available)
        // 关闭后的注册是 no-op
        web.page(schemaPage("b")).close()
        assertNull(web.findPage("b"))

        val again = registry.bind("p", "P", "1.1", null)
        again.page(schemaPage("a"))
        assertEquals("1.1", registry.manifest(WebRole.USER, false).plugins.single().version)
        assertEquals(1, registry.pageCount("p"))
    }

    @Test
    fun `manifest 按角色过滤 排序 isolation 与 entry`() {
        val registry = WebUiRegistry()
        val web = registry.bind("wordbank", "词库", "1.4.0", null)
        web.page(schemaPage("admin-only", minRole = WebRole.ADMIN, navOrder = 0))
        web.page(schemaPage("later", navOrder = 5))
        web.page(schemaPage("first", navOrder = 1))
        web.page(WebPage.Custom("editor", "编辑器", entry = "web/editor-3f9a1c.js", minRole = WebRole.USER, navOrder = 2, isolation = Isolation.SHADOW))
        web.widget(WebWidget("today", "今日", UiNode.Text(text = "x"), minRole = WebRole.ADMIN))

        val user = registry.manifest(WebRole.USER, forceIframe = false)
        val pages = user.plugins.single().pages
        assertEquals(listOf("first", "editor", "later"), pages.map { it.id })
        assertTrue(user.plugins.single().widgets.isEmpty())
        val editor = pages.single { it.id == "editor" }
        assertEquals("custom", editor.kind)
        assertEquals("/plugin-assets/wordbank/1.4.0/editor-3f9a1c.js", editor.entry)
        assertEquals("shadow", editor.isolation)
        assertNull(pages.first().entry)
        assertNull(pages.first().isolation)
        assertEquals("schema", pages.first().kind)
        assertEquals("user", pages.first().minRole)

        val admin = registry.manifest(WebRole.ADMIN, forceIframe = true)
        assertEquals("iframe", admin.isolation)
        assertEquals("iframe", admin.plugins.single().pages.single { it.id == "editor" }.isolation)
        assertEquals("/p/wordbank", admin.plugins.single().widgets.single().link)
        assertEquals(4, admin.plugins.single().pages.size)
    }

    @Test
    fun `schema 编码 sources 自动补全 topic 规范化 可选字段省略`() {
        val web = WebUiRegistry().bind("signin", "签到", "1.0", null) as PluginWebUi
        WebUiBuilder(web).page("dash", title = "看板") {
            source("ranking", query = mapOf("limit" to "10"), refreshSec = 30, topics = listOf("updated", "plugin.other.x"))
            grid(columns = "2:1") {
                stat("今日", bind = "summary.today")
                table(bind = "ranking.items", search = listOf("name")) { column("name", "昵称") }
            }
        }
        val schema = web.findPage("dash")!!.schema!!
        assertEquals(2, schema["schema"]!!.jsonPrimitive.content.toInt())
        val sources = schema["sources"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("ranking", "summary"), sources.map { it["name"]!!.jsonPrimitive.content })
        assertEquals(
            listOf("plugin.signin.updated", "plugin.other.x"),
            sources[0]["topics"]!!.jsonArray.map { it.jsonPrimitive.content },
        )
        val layout = schema["layout"]!!.jsonObject
        assertEquals("grid", layout["type"]!!.jsonPrimitive.content)
        assertEquals("2:1", layout["columns"]!!.jsonPrimitive.content)
        val stat = layout["children"]!!.jsonArray[0].jsonObject
        assertEquals(setOf("type", "label", "bind"), stat.keys, "null 字段不输出")
        val table = layout["children"]!!.jsonArray[1].jsonObject
        assertEquals(JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("name"))), table["searchable"])
    }

    @Test
    fun `schema v2 编码 overlay filters server table 与字段约束`() {
        val web = WebUiRegistry().bind("manage", "管理", "1.0", null) as PluginWebUi
        WebUiBuilder(web).page("records", title = "记录") {
            filters {
                search("keyword", "关键词")
                select("state", "状态", listOf(FieldOption("active", "启用")))
                dateRange("from", "to", "创建日期")
            }
            drawer("detail", title = "详情") {
                source("detail", query = mapOf("id" to "{param.id}"), topics = listOf("changed"))
                text(bind = "detail.name")
            }
            dialog("edit", title = "编辑") {
                form("save") {
                    text("name", "名称", required = true, minLength = 2, maxLength = 40)
                    selectFrom("group", "群组", source = "groups", query = mapOf("region" to "{form.region}"))
                }
            }
            card("操作") {
                headerOpenOverlay("detail", "查看", params = mapOf("id" to "{query.id}"))
            }
            table(
                bind = "records.items",
                rowKey = "id",
                server = ServerTable(totalBind = "records.total"),
                selectable = true,
            ) {
                column("name", "名称")
                openOverlay("detail", "详情", params = mapOf("id" to "{row.id}"))
                bulkAction("archive", "归档", confirm = "确认归档所选记录？")
            }
        }

        val schema = web.findPage("records")!!.schema!!
        assertEquals(2, schema["schema"]!!.jsonPrimitive.content.toInt())
        val nodes = schema["layout"]!!.jsonObject["children"]!!.jsonArray.map { it.jsonObject }
        val filters = nodes.first { it["type"]!!.jsonPrimitive.content == "filters" }
        assertEquals("date-range", filters["fields"]!!.jsonArray[2].jsonObject["kind"]!!.jsonPrimitive.content)

        val drawer = nodes.first { it["type"]!!.jsonPrimitive.content == "drawer" }
        val overlaySource = drawer["sources"]!!.jsonArray.single().jsonObject
        assertEquals("{param.id}", overlaySource["query"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals("plugin.manage.changed", overlaySource["topics"]!!.jsonArray.single().jsonPrimitive.content)

        val edit = nodes.first { it["type"]!!.jsonPrimitive.content == "dialog" }
        val fields = edit["children"]!!.jsonArray.single().jsonObject["fields"]!!.jsonArray.map { it.jsonObject }
        assertEquals("2", fields[0]["minLength"]!!.jsonPrimitive.content)
        assertEquals("groups", fields[1]["optionsSource"]!!.jsonObject["source"]!!.jsonPrimitive.content)

        val card = nodes.first { it["type"]!!.jsonPrimitive.content == "card" }
        assertEquals("openOverlay", card["actions"]!!.jsonArray.single().jsonObject["kind"]!!.jsonPrimitive.content)
        val table = nodes.first { it["type"]!!.jsonPrimitive.content == "table" }
        assertEquals("records.total", table["server"]!!.jsonObject["totalBind"]!!.jsonPrimitive.content)
        assertEquals("true", table["selectable"]!!.jsonPrimitive.content)
        assertEquals("archive", table["bulkActions"]!!.jsonArray.single().jsonObject["action"]!!.jsonPrimitive.content)
        assertEquals("openOverlay", table["rowActions"]!!.jsonArray.single().jsonObject["kind"]!!.jsonPrimitive.content)
    }

    @Test
    fun `publish 发布到 plugin id topic`() = runBlocking {
        val hub = EventHub()
        val web = WebUiRegistry(hub).bind("signin", "签到", "1.0", null)
        val got = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) { hub.subscribe(TopicFilter.parse("plugin.signin.*")).take(2).toList() }
        }
        while (hub.subscriberCount == 0) yield()
        web.publish("updated", mapOf("qq" to 10001))
        web.publish("plugin.signin.ranking.changed")
        val frames = got.await()
        assertEquals(listOf("plugin.signin.updated", "plugin.signin.ranking.changed"), frames.map { it.topic })
        assertEquals("10001", frames[0].data.jsonObject["qq"]!!.jsonPrimitive.content)
        assertThrows<IllegalArgumentException> { web.publish("a.*") }
    }

    @Test
    fun `控制台未启用时 bind 返回 no-op`() {
        val web = WebUiRegistry(enabled = false).bind("p", "P", "1", null)
        assertFalse(web.available)
        assertTrue(web === WebUi.NOOP)
    }

    @Test
    fun `asset 读取 xkbot-web json 与 vite manifest 只读插件自己的 web 目录`(@TempDir dir: Path) {
        val root = dir.resolve("plugin")
        Files.createDirectories(root.resolve("web/.vite"))
        Files.writeString(root.resolve("web/xkbot-web.json"), """{"editor":"editor-abc.js"}""")
        Files.writeString(root.resolve("web/.vite/manifest.json"), """{"src/other.ts":{"file":"other-123.js","name":"other","isEntry":true}}""")
        Files.writeString(root.resolve("web/editor-abc.js"), "export default {}")
        Files.writeString(dir.resolve("secret.txt"), "top secret")
        val cl = URLClassLoader(arrayOf(root.toUri().toURL()), null)
        val web = WebUiRegistry().bind("p", "P", "1", cl) as PluginWebUi
        assertEquals("editor-abc.js", web.asset("editor"))
        assertEquals("other-123.js", web.asset("other"))
        assertEquals("other-123.js", web.asset("src/other.ts"))
        assertNull(web.asset("missing"))
        assertEquals("export default {}", web.readAsset("editor-abc.js")!!.decodeToString())
        assertNull(web.readAsset("../secret.txt"))
        assertNull(web.readAsset("../../secret.txt"))
        assertNull(web.readAsset("."))
        cl.close()
    }

    @Test
    fun `关闭后不再持有 ClassLoader`() {
        val registry = WebUiRegistry()
        var cl: URLClassLoader? = URLClassLoader(arrayOf(), null)
        val ref = WeakReference(cl)
        val web = registry.bind("p", "P", "1", cl) as PluginWebUi
        var handler: (suspend (top.zoyn.xkbot.api.web.WebCall) -> Any?)? = { cl.hashCode() }
        val handle = web.dataSource("x", handler = handler!!)
        handler = null
        assertNotNull(web.classLoader())
        handle.close()
        web.close()
        cl!!.close()
        cl = null
        repeat(20) {
            if (ref.get() == null) return
            System.gc()
            Thread.sleep(50)
        }
        assertNull(ref.get(), "关闭后注册表仍持有 ClassLoader")
    }

    @Test
    fun `资源路径校验`() {
        assertTrue(isSafeAssetPath("editor-abc.js"))
        assertTrue(isSafeAssetPath("chunks/a-1.js"))
        for (bad in listOf("", "/abs.js", "../x", "a/../b", "a/./b", "a//b", "a\\b", "C:/x", "a\u0000b")) {
            assertFalse(isSafeAssetPath(bad), bad)
        }
    }
}
