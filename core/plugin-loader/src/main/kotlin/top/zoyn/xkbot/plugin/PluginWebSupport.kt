package top.zoyn.xkbot.plugin

import top.zoyn.xkbot.api.web.WebUi
import kotlin.reflect.KClass

/**
 * 为每个插件创建 [WebUi] 门面（DESIGN §3.3 接入点）。plugin-loader 不依赖 web-console，
 * 由 app 组装时注入真正的实现（WebUiRegistry）；默认 [NOOP]（控制台未启用）。
 *
 * 返回的门面若实现 [AutoCloseable]，插件卸载 / 加载失败回滚时由 [JarPluginManager] 关闭，
 * 实现方应借此移除该插件残留的全部注册项并释放对 [classLoader] 的引用。
 */
public fun interface PluginWebUiFactory {
    public fun create(pluginId: String, name: String, version: String, classLoader: ClassLoader): WebUi

    public companion object {
        public val NOOP: PluginWebUiFactory = PluginWebUiFactory { _, _, _, _ -> WebUi.NOOP }
    }
}

/**
 * 一个 `@Config` 字段的绑定（Tier 0 配置表单用，API-CONTRACT §7.5）。
 *
 * - [file]：配置文件名（`config.conf` / `<key>.conf`），相对插件数据目录
 * - [type]：字段声明类型（data class）
 * - [current]：字段当前值（框架注入 / 热重载后的值）
 * - [save]：经插件的 `ConfigStore.save` 写回文件并立即更新字段；文件监听随后触发 `ConfigReloadEvent`
 *
 * 持有插件实例，只保存在 [JarPluginManager] 的已加载表中，卸载时随之丢弃。
 */
public class PluginConfigBinding(
    public val file: String,
    public val propertyName: String,
    public val type: KClass<*>,
    private val reader: () -> Any?,
    private val writer: (Any) -> Unit,
) {
    public fun current(): Any? = reader()

    public fun save(value: Any) {
        require(type.isInstance(value)) { "配置值类型不匹配：期望 ${type.qualifiedName}，收到 ${value::class.qualifiedName}" }
        writer(value)
    }
}
