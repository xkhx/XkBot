package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * 插件信息 DTO（供 Web 控制台展示）。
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
)

/**
 * 插件列表服务：把已加载插件描述符转为 [PluginDto]。
 *
 * 由 WebConsoleServer 注入数据源 lambda，避免直接耦合 JarPluginManager。
 */
public class PluginService(
    private val provider: () -> List<PluginDto>,
) {
    public fun list(): List<PluginDto> = provider()
}
