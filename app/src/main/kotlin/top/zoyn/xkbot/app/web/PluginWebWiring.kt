package top.zoyn.xkbot.app.web

import top.zoyn.xkbot.plugin.JarPluginManager
import top.zoyn.xkbot.plugin.PluginWebUiFactory
import top.zoyn.xkbot.web.event.EventHub
import top.zoyn.xkbot.web.plugin.PluginConfigAccess
import top.zoyn.xkbot.web.plugin.PluginConfigFile
import top.zoyn.xkbot.web.plugin.WebUiRegistry
import kotlin.reflect.KClass

/**
 * Web 控制台 P4 的 app 侧组装：插件页面注册表、插件门面工厂、`@Config` 访问。
 *
 * BootstrapMain 只需：
 * 1. 构造本对象（`enabled = config.webConsole.enabled`）
 * 2. 构造 [JarPluginManager] 时传 `webUiFactory = pluginWeb.webUiFactory`，并在 `loadAll()` 前 [attachPluginManager]
 * 3. 构造 WebConsoleServer 时传 `webUiRegistry = pluginWeb.registry`、`pluginConfigAccess = pluginWeb.configAccess`
 * 4. [OverviewWiring.pageCounter] 指向 [pageCount]（`PluginDto.pages`）
 *
 * 注册表在插件加载前就要存在（插件 onEnable 时注册页面），而 Web 控制台在插件启用之后才启动，
 * 所以它独立于 WebConsoleServer 构造。Web 控制台未启用时门面一律为 no-op（`available = false`）。
 */
public class PluginWebWiring(
    eventHub: EventHub,
    enabled: Boolean,
) {
    public val registry: WebUiRegistry = WebUiRegistry(eventHub, enabled)

    @Volatile private var pluginManager: JarPluginManager? = null

    /** 交给 JarPluginManager：为每个插件创建绑定 id / 版本 / ClassLoader 的门面。 */
    public val webUiFactory: PluginWebUiFactory = PluginWebUiFactory { id, name, version, classLoader ->
        registry.bind(id, name, version, classLoader)
    }

    /** 交给 WebConsoleServer：Tier 0 配置表单读写已加载插件的 `@Config` 字段。 */
    public val configAccess: PluginConfigAccess = PluginConfigAccess { id ->
        val pm = pluginManager ?: return@PluginConfigAccess null
        pm.configBindings(id)?.map { b ->
            object : PluginConfigFile {
                override val file: String = b.file
                override val type: KClass<*> = b.type
                override fun current(): Any? = b.current()
                override fun save(value: Any) = b.save(value)
            }
        }
    }

    public fun attachPluginManager(pm: JarPluginManager) {
        pluginManager = pm
    }

    /** 插件已注册的页面数。 */
    public fun pageCount(pluginId: String): Int = registry.pageCount(pluginId)
}
