package top.zoyn.xkbot.api.plugin

import org.slf4j.Logger
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * 单个插件运行期内通过框架 DSL / 工厂注册的资源 handle 表。
 *
 * 设计要点: 
 * - **登记顺序**: `track` 按调用顺序追加；`closeAll` 反向（LIFO）关闭。
 * - **失败隔离**: 单个 close 抛异常不会阻断其它资源关闭，仅记录日志。
 * - **重复关闭安全**: `closeAll` 会清空内部列表，再次调用是 no-op。
 *
 * 该类**不是公共 SPI**，仅供 [PluginContext] 实现侧使用；插件作者无需直接接触。
 */
public class PluginResourceScope(
    private val pluginId: String,
    private val logger: Logger? = null,
) {

    private val closeables = ConcurrentLinkedDeque<AutoCloseable>()

    /** 登记一个 [AutoCloseable]，并返回原对象方便链式使用。 */
    public fun <T : AutoCloseable> track(closeable: T): T {
        closeables.addLast(closeable)
        return closeable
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
                item.close()
            } catch (t: Throwable) {
                logger?.warn("插件 {} 资源关闭失败: {}", pluginId, t.message, t)
            }
        }
    }

    /** 当前已登记的资源数量；调试用。 */
    public fun size(): Int = closeables.size
}
