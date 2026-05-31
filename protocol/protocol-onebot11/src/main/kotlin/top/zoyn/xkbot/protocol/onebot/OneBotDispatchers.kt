package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/**
 * OneBot 协议层专用 dispatcher 工厂。
 *
 * 事件分派 dispatcher 与 WS 读循环（[kotlinx.coroutines.Dispatchers.IO]）**物理隔离**：
 * 用独立的固定线程池，而非 IO 的 limitedParallelism 视图。原因——
 * limitedParallelism 仍从 IO 的共享 64 线程池借线程，IO 被全局其它任务（存储 / ktor /
 * 其它插件）打满时，读循环依旧可能饿死。独立线程池则彻底切断这种耦合：即便事件处理
 * 全部阻塞占满事件池，读循环与 echo 路由所在的 IO 池完全不受影响。
 *
 * 线程数：默认按 CPU 核数取一个适中值（最少 4，最多 16）。事件处理多为 IO 等待型
 * （监听器调外部 API），不是 CPU 密集，给够并发即可；上限防止个别阻塞插件无限占线程。
 */
internal object OneBotDispatchers {

    /** 事件分派线程池线程数；可被覆盖（测试 / 调优）。 */
    private val eventThreads: Int =
        (Runtime.getRuntime().availableProcessors() * 2).coerceIn(4, 16)

    /**
     * 为一个连接创建事件分派 dispatcher。守护线程，进程退出不阻塞 JVM。
     *
     * 调用方在连接关闭时应 close 返回的 dispatcher 释放线程（见 [closeQuietly]）。
     */
    fun newEventDispatcher(sessionLabel: String): CoroutineDispatcher {
        val counter = AtomicInteger(0)
        val factory = ThreadFactory { r ->
            Thread(r, "xkbot-onebot-event-${sessionLabel}-${counter.incrementAndGet()}").apply {
                isDaemon = true
            }
        }
        return Executors.newFixedThreadPool(eventThreads, factory).asCoroutineDispatcher()
    }

    /** 安静关闭一个由 [newEventDispatcher] 创建的 dispatcher，忽略异常。 */
    fun closeQuietly(dispatcher: CoroutineDispatcher?) {
        if (dispatcher == null) return
        runCatching { (dispatcher as? AutoCloseable)?.close() }
    }
}
