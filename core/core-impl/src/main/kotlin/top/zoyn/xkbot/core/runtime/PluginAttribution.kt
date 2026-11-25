package top.zoyn.xkbot.core.runtime

/**
 * 把异常 / 监听器归因到具体插件（API-CONTRACT §6 `PluginErrorEvent.pluginId`）。
 *
 * 依据：plugin-loader 给每个插件的 ClassLoader 命名为 `xkbot-plugin-<id>`（预扫描用的
 * `xkbot-plugin-prescan` 除外）。core-impl 不依赖 plugin-loader，因此只按名称约定识别。
 *
 * - 监听器：`on<E> {}` 是 inline 函数，传给事件总线的 lambda 类编译在插件 jar 里，
 *   其 ClassLoader 就是插件的 ClassLoader
 * - 协程未捕获异常：从栈帧的 `classLoaderName`（JDK 9+）里找第一个插件帧
 */
public object PluginAttribution {
    public const val LOADER_PREFIX: String = "xkbot-plugin-"
    private const val PRESCAN = "xkbot-plugin-prescan"

    /** 由 ClassLoader 名称解析插件 id；不是插件 ClassLoader 返回 null。 */
    public fun idFromLoaderName(name: String?): String? {
        if (name == null || !name.startsWith(LOADER_PREFIX) || name == PRESCAN) return null
        return name.removePrefix(LOADER_PREFIX).takeIf { it.isNotEmpty() }
    }

    /** 沿父链查找插件 ClassLoader。 */
    public fun fromClassLoader(loader: ClassLoader?): String? {
        var cl = loader
        var depth = 0
        while (cl != null && depth < 8) {
            idFromLoaderName(cl.name)?.let { return it }
            cl = cl.parent
            depth++
        }
        return null
    }

    /** 在异常（含 cause / suppressed 链）的栈帧里找第一个属于插件 ClassLoader 的帧。 */
    public fun fromThrowable(t: Throwable?): String? {
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        val queue = ArrayDeque<Throwable>()
        if (t != null) queue.add(t)
        while (queue.isNotEmpty() && seen.size < 16) {
            val cur = queue.removeFirst()
            if (!seen.add(cur)) continue
            for (frame in cur.stackTrace) {
                idFromLoaderName(frame.classLoaderName)?.let { return it }
            }
            cur.cause?.let(queue::add)
            cur.suppressed.forEach(queue::add)
        }
        return null
    }

    /** 监听器异常的归因：先看监听器 lambda 的 ClassLoader，再看异常栈；都拿不到返回 [fallback]。 */
    public fun resolve(listener: Any?, cause: Throwable?, fallback: String): String =
        fromClassLoader(listener?.javaClass?.classLoader) ?: fromThrowable(cause) ?: fallback
}
