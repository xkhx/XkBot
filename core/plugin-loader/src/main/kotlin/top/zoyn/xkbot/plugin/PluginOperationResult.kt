package top.zoyn.xkbot.plugin

/**
 * 插件卸载操作结果。
 */
public sealed interface PluginUnloadResult {
    /** 卸载成功。 */
    public data object Success : PluginUnloadResult

    /** 目标插件未加载。 */
    public data object NotFound : PluginUnloadResult

    /** 目标插件被其他插件硬依赖，无法卸载。 */
    public data class DependedBy(public val dependents: List<String>) : PluginUnloadResult

    /** 卸载过程中发生异常。 */
    public data class Failed(public val cause: Throwable) : PluginUnloadResult
}

/**
 * 插件加载操作结果。
 */
public sealed interface PluginLoadResult {
    /** 加载成功。 */
    public data object Success : PluginLoadResult

    /** plugins/ 目录下找不到匹配 id 的 jar。 */
    public data object NotFound : PluginLoadResult

    /** 同 id 插件已加载。 */
    public data object AlreadyLoaded : PluginLoadResult

    /** 缺少硬依赖。 */
    public data class MissingDependency(public val missing: List<String>) : PluginLoadResult

    /** 加载过程中发生异常。 */
    public data class Failed(public val cause: Throwable) : PluginLoadResult
}

/**
 * 插件重载操作结果。
 */
public sealed interface PluginReloadResult {
    /** 重载成功。 */
    public data object Success : PluginReloadResult

    /** 卸载阶段失败。 */
    public data class UnloadFailed(public val reason: PluginUnloadResult) : PluginReloadResult

    /** 加载阶段失败。 */
    public data class LoadFailed(public val reason: PluginLoadResult) : PluginReloadResult
}
