package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * 插件信息 DTO（供 Web 控制台展示）。
 *
 * API-CONTRACT §6 新增字段：
 * - [state]：`enabled` / `unloaded` / `failed`（`plugins/` 里存在但未加载的 jar 也会列出）
 * - [file]：jar 文件名；[commands]：注册的顶层命令名（含别名）
 * - [resources]：资源作用域按 kind 计数（`command` / `listener` / `task` / `service` / `web` / `other`）
 * - [pages]：注册的 Web 页面数（P4 前恒为 0）；[error]：`failed` 时的原因
 */
@Serializable
public data class PluginDto(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val authors: List<String> = emptyList(),
    val depends: List<String> = emptyList(),
    val softDepends: List<String> = emptyList(),
    val permissions: List<String> = emptyList(),
    val state: String = "enabled",
    val file: String = "",
    val commands: List<String> = emptyList(),
    val resources: Map<String, Int> = emptyMap(),
    val pages: Int = 0,
    val error: String? = null,
    /** 插件是否声明了可在控制台编辑的 `@Config` 配置（仅已加载插件可知，其余为 false）。 */
    val hasConfig: Boolean = false,
)

/**
 * 插件操作结果 DTO（供 Web 控制台展示）。
 *
 * - [ok]：操作是否最终成功（HTTP 仍为 200，业务结果写在 body 里，便于前端统一渲染）
 * - [message]：人类可读的中文结果消息，与控制台 `/plugin` 命令保持一致
 */
@Serializable
public data class PluginActionResult(
    val ok: Boolean,
    val message: String,
)

/**
 * 插件列表 + 启停 / 重载服务：把已加载插件描述符转为 [PluginDto]，并把 Web 端的
 * load / unload / reload 动作桥到 [top.zoyn.xkbot.plugin.JarPluginManager]。
 *
 * 由 WebConsoleServer 注入数据源 / 动作 lambda，避免直接耦合 JarPluginManager。
 * 三个动作 lambda 的语义对齐 `BootstrapMain.formatLoadResult / formatUnloadResult /
 * formatReloadResult`，调用方负责把 sealed result 转成 [PluginActionResult]。
 */
public class PluginService(
    private val provider: () -> List<PluginDto>,
    private val onLoad: (suspend (id: String) -> PluginActionResult)? = null,
    private val onUnload: (suspend (id: String) -> PluginActionResult)? = null,
    private val onReload: (suspend (id: String) -> PluginActionResult)? = null,
    /** 每个 jar 最近一次加载失败（`GET /api/plugins/failures`）；默认空。 */
    private val failuresProvider: () -> List<top.zoyn.xkbot.web.overview.PluginFailureDto> = { emptyList() },
) {
    public fun list(): List<PluginDto> = provider()

    public fun failures(): List<top.zoyn.xkbot.web.overview.PluginFailureDto> = failuresProvider()

    /** 是否启用了写操作（load / unload / reload）。 */
    public val mutationsEnabled: Boolean
        get() = onLoad != null && onUnload != null && onReload != null

    public suspend fun load(id: String): PluginActionResult =
        onLoad?.invoke(id) ?: disabled("load")

    public suspend fun unload(id: String): PluginActionResult =
        onUnload?.invoke(id) ?: disabled("unload")

    public suspend fun reload(id: String): PluginActionResult =
        onReload?.invoke(id) ?: disabled("reload")

    private fun disabled(action: String): PluginActionResult =
        PluginActionResult(ok = false, message = "Web 控制台未启用插件 $action 操作")
}
