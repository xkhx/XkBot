package top.zoyn.xkbot.app.web

import top.zoyn.xkbot.api.config.Config
import top.zoyn.xkbot.api.config.WebField
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import top.zoyn.xkbot.api.web.ActionResult
import top.zoyn.xkbot.api.web.WebRole

/*
 * 供 PluginWebWiringTest 打进临时 jar 的测试插件。测试只按类名从 classpath 复制 .class 文件，
 * 不在测试代码里引用这些类（否则测试 ClassLoader 也会加载一份，干扰 ClassLoader 泄漏检测）。
 */

public data class WebTestPluginConfig(
    @WebField(label = "问候语") val greeting: String = "hi",
    @WebField(label = "密钥", secret = true) val token: String = "s3cret",
)

public class WebTestPlugin : XkBotPlugin() {
    @Config
    public lateinit var config: WebTestPluginConfig

    override suspend fun onEnable() {
        webUi {
            dataSource("summary") { mapOf("greeting" to config.greeting) }
            action("reset", minRole = WebRole.ADMIN) { ActionResult.ok("done") }
            page("dashboard", title = "测试看板") { stat("问候", bind = "summary.greeting") }
            page("logs", title = "日志", navOrder = 1) { logView() }
            widget("mini", title = "小组件") { text(bind = "summary.greeting") }
        }
    }
}
