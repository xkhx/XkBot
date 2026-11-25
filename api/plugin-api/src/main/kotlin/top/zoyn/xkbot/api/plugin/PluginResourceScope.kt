package top.zoyn.xkbot.api.plugin

import org.slf4j.Logger
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 单个插件运行期内通过框架 DSL / 工厂注册的资源 handle 表。
 *
 * 设计要点: 
 * - **登记顺序**: `track` 按调用顺序追加；`closeAll` 反向（LIFO）关闭。
 * - **失败隔离**: 单个 close 抛异常不会阻断其它资源关闭，仅记录日志。
 * - **重复关闭安全**: `closeAll` 会清空内部列表，再次调用是 no-op。
 * - **分类计数**: 每个 handle 带一个 kind（见 [KIND_COMMAND] 等常量），[countsByKind] 供 Web 控制台
 *   插件详情展示「资源作用域计数」。
 *
 * 该类**不是公共 SPI**，仅供 [PluginContext] 实现侧使用；插件作者无需直接接触。
 */
public class PluginResourceScope(
    private val pluginId: String,
    private val logger: Logger? = null,
) {

    private class Entry(val closeable: AutoCloseable, val kind: String)

    private val closeables = ConcurrentLinkedDeque<Entry>()
    private val _commandNames = CopyOnWriteArrayList<String>()

    /** 该插件注册的顶层命令名（含别名）。热卸载时用于清理 CommandDescriptionRegistry。 */
    public val commandNames: List<String> get() = _commandNames.toList()

    /**
     * 登记一个 [AutoCloseable]，并返回原对象方便链式使用。
     *
     * @param kind 资源分类：`command` / `listener` / `task` / `service` / `web` / `other`（默认）。
     *  `@JvmOverloads` 保留旧的单参数签名，已编译的插件（内联了 `on<E> {}`）无需重新编译。
     */
    @JvmOverloads
    public fun <T : AutoCloseable> track(closeable: T, kind: String = KIND_OTHER): T {
        closeables.addLast(Entry(closeable, kind.ifBlank { KIND_OTHER }))
        return closeable
    }

    /** 登记一个命令名（含别名），热卸载时框架据此清理命令描述注册表。 */
    public fun trackCommandName(name: String) {
        _commandNames.add(name)
    }

    /**
     * 反向关闭所有 handle，单个失败不影响后续。
     *
     * 关闭流程结束后内部表清空，再次调用安全。
     */
    public fun closeAll() {
        while (true) {
            val item = closeables.pollLast() ?: break
            try {
                item.closeable.close()
            } catch (t: Throwable) {
                logger?.warn("插件 {} 资源关闭失败: {}", pluginId, t.message, t)
            }
        }
        _commandNames.clear()
    }

    /** 当前已登记的资源数量；调试用。 */
    public fun size(): Int = closeables.size

    /** 按 kind 汇总当前已登记的资源数量；没有登记过的 kind 不出现在结果里。 */
    public fun countsByKind(): Map<String, Int> {
        val result = LinkedHashMap<String, Int>()
        for (e in closeables) result[e.kind] = (result[e.kind] ?: 0) + 1
        return result
    }

    public companion object {
        public const val KIND_COMMAND: String = "command"
        public const val KIND_LISTENER: String = "listener"
        public const val KIND_TASK: String = "task"
        public const val KIND_SERVICE: String = "service"
        public const val KIND_WEB: String = "web"
        public const val KIND_OTHER: String = "other"
    }
}
