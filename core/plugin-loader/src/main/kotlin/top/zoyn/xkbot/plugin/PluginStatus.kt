package top.zoyn.xkbot.plugin

import top.zoyn.xkbot.api.plugin.PluginDescription

/**
 * 某个 jar 最近一次加载失败的记录（API-CONTRACT §6 `GET /api/plugins/failures`）。
 *
 * @property id 插件 id；描述文件都读不出来时为 null
 * @property file jar 文件名（不含目录），作为记录的主键
 * @property reason 人类可读原因
 * @property at 失败时间 epochMillis
 */
public data class PluginLoadFailure(
    val id: String?,
    val file: String,
    val reason: String,
    val at: Long,
)

/** 插件状态（`plugin.state` 事件的 `state` 字段，取 [wire]）。 */
public enum class PluginState(public val wire: String) {
    ENABLED("enabled"),
    RELOADING("reloading"),
    UNLOADED("unloaded"),
    FAILED("failed"),
}

/**
 * 插件状态变化回调。plugin-loader 不依赖 web-console，由 app 侧把它接到 `eventHub.publish("plugin.state", ...)`。
 *
 * 触发点：启动期加载 / 启用、`loadPlugin`、`unloadPlugin`、`reloadPlugin`（先 RELOADING，再 ENABLED / FAILED），
 * 以及各类加载失败。控制台 `/plugin` 命令与 Web 走同一组方法，因此同样覆盖。
 *
 * 回调在调用线程同步执行，不应阻塞；抛出的异常只打 warn。
 */
public fun interface PluginStateListener {
    public fun onStateChanged(id: String, state: PluginState, version: String?)
}

/**
 * `plugins/` 目录里的一个 jar（不论是否已加载）。
 *
 * @property file jar 文件名
 * @property description 描述文件内容；解析失败为 null
 * @property loaded 是否已加载
 */
public data class PluginJarInfo(
    val file: String,
    val description: PluginDescription?,
    val loaded: Boolean,
)
