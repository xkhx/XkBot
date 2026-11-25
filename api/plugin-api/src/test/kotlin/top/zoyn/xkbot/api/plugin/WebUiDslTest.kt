package top.zoyn.xkbot.api.plugin

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.web.ActionResult
import top.zoyn.xkbot.api.web.WebActionHandler
import top.zoyn.xkbot.api.web.WebDataHandler
import top.zoyn.xkbot.api.web.WebPage
import top.zoyn.xkbot.api.web.WebRole
import top.zoyn.xkbot.api.web.WebUi
import top.zoyn.xkbot.api.web.WebWidget

/** `XkBotPlugin.webUi {}`：注册项登记到资源作用域（kind = web），closeAll 时全部注销。 */
class WebUiDslTest {

    private class RecordingWebUi : WebUi {
        val active = mutableListOf<String>()
        override val available: Boolean = true
        private fun reg(name: String): AutoCloseable {
            active += name
            return AutoCloseable { active -= name }
        }
        override fun page(page: WebPage) = reg("page:${page.id}")
        override fun widget(widget: WebWidget) = reg("widget:${widget.id}")
        override fun dataSource(name: String, minRole: WebRole, handler: WebDataHandler) = reg("data:$name:${minRole.wire}")
        override fun action(name: String, minRole: WebRole, audit: Boolean, handler: WebActionHandler) =
            reg("action:$name:${minRole.wire}")
        override fun publish(topic: String, payload: Any?) = Unit
    }

    @Test
    fun `webUi 注册项登记为 web 资源 closeAll 后全部注销`() = runBlocking {
        val web = RecordingWebUi()
        val ctx = StubPluginContext(web = web)
        val plugin = object : XkBotPlugin() {
            override suspend fun onEnable() {
                webUi {
                    dataSource("summary") { mapOf("today" to 1) }
                    action("reset") { ActionResult.ok("done") }
                    page("dashboard", title = "看板") { stat("今日", bind = "summary.today") }
                    widget("today", title = "今日") { stat("今日", bind = "summary.today") }
                }
            }
        }
        plugin.injectContext(ctx)
        plugin.onEnable()

        assertEquals(
            listOf("data:summary:user", "action:reset:admin", "page:dashboard", "widget:today"),
            web.active,
        )
        assertEquals(mapOf("web" to 4), ctx.resourceScope.countsByKind())

        ctx.resourceScope.closeAll()
        assertTrue(web.active.isEmpty())
    }

    @Test
    fun `默认上下文的 web 为 no-op`() = runBlocking {
        val ctx = StubPluginContext()
        assertFalse(ctx.web.available)
        val plugin = object : XkBotPlugin() {
            override suspend fun onEnable() {
                webUi {
                    // 控制台未启用时 customPage 不要求 entry
                    customPage("editor", title = "编辑器") { entryAsset("editor") }
                    page("p", title = "P") { text("hi") }
                }
            }
        }
        plugin.injectContext(ctx)
        plugin.onEnable()
        ctx.resourceScope.closeAll()
    }
}
