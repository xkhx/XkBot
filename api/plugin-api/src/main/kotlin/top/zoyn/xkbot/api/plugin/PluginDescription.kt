package top.zoyn.xkbot.api.plugin

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import top.zoyn.xkbot.api.permission.PermissionDeclaration

/**
 * 插件描述（来自 jar 内根路径 `xkbot-plugin.json`；兼容旧路径 `META-INF/xkbot-plugin.json`）。
 */
@Serializable
public data class PluginDescription(
    public val id: String,
    public val name: String,
    public val version: String,
    /** 主类全限定名，必须继承 [XkBotPlugin]。 */
    public val main: String,
    public val authors: List<String> = emptyList(),
    /** 插件描述，用于 /help 和 Web 控制台展示。 */
    public val description: String = "",
    /** 硬依赖插件 id 列表，缺一即无法启用。 */
    public val depends: List<String> = emptyList(),
    /** 软依赖插件 id 列表，仅决定加载顺序。 */
    @SerialName("softDepends") public val softDepends: List<String> = emptyList(),
    /** 加载权重，越小越早。 */
    public val loadOrder: Int = 0,
    public val permissions: List<PermissionDeclaration> = emptyList(),
)
