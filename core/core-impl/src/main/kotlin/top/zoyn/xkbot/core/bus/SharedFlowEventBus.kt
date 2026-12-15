package top.zoyn.xkbot.core.bus

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.event.CancellableEvent
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.event.PluginErrorEvent
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 基于优先级排序的事件总线实现。
 *
 * - 同步分发: 在调用 [publish] 的协程中按优先级顺序串行调用监听器，便于实现取消语义
 *   （[CancellableEvent] 被取消后跳过后续 `receiveCancelled = false` 的监听器）。
 * - 监听器抛出的异常会被捕获并 logger.error；如果事件本身不是 [PluginErrorEvent]，再额外发布一个 [PluginErrorEvent]。
 */
public class SharedFlowEventBus(
    private val scope: CoroutineScope,
) : EventBus {

    private val logger = LoggerFactory.getLogger(SharedFlowEventBus::class.java)
    private val listenersByType: MutableMap<Class<*>, MutableList<Subscription<out Event>>> = ConcurrentHashMap()
    private val seq = AtomicLong()

    override fun <E : Event> subscribe(
        eventType: Class<E>,
        priority: EventPriority,
        listener: suspend (E) -> Unit,
    ): ListenerRegistration = subscribe(eventType, priority, false, listener)

    override fun <E : Event> subscribe(
        eventType: Class<E>,
        priority: EventPriority,
        receiveCancelled: Boolean,
        listener: suspend (E) -> Unit,
    ): ListenerRegistration {
        @Suppress("UNCHECKED_CAST")
        val erased: suspend (Event) -> Unit = listener as suspend (Event) -> Unit
        val sub = Subscription<Event>(seq.incrementAndGet(), priority, receiveCancelled, erased)
        val list = listenersByType.computeIfAbsent(eventType) { mutableListOf() }
        synchronized(list) {
            list += sub
            list.sortWith(compareBy<Subscription<out Event>>({ it.priority.order }, { it.id }))
        }
        return ListenerRegistration {
            val l = listenersByType[eventType] ?: return@ListenerRegistration
            synchronized(l) { l.remove(sub) }
        }
    }

    override suspend fun publish(event: Event) {
        val matched = collectMatchingListeners(event)
        for (sub in matched) {
            // 事件被前序监听器取消：跳过后续未声明接收已取消事件的监听器
            if (!sub.receiveCancelled && event is CancellableEvent && event.isCancelled) continue
            try {
                sub.listener(event)
            } catch (t: Throwable) {
                logger.error("事件监听器抛出异常: type={} priority={}", event.javaClass.name, sub.priority, t)
                if (event !is PluginErrorEvent) {
                    // 能确定所属插件时填真实 id（监听器 lambda 的 ClassLoader / 异常栈），否则保留 <listener>
                    val pluginId = top.zoyn.xkbot.core.runtime.PluginAttribution.resolve(sub.listener, t, "<listener>")
                    scope.launch {
                        try {
                            publish(PluginErrorEvent(pluginId = pluginId, cause = t))
                        } catch (ignored: Throwable) {
                            // 防止级联抛错
                        }
                    }
                }
            }
        }
    }

    private fun collectMatchingListeners(event: Event): List<Subscription<out Event>> {
        val result = mutableListOf<Subscription<out Event>>()
        for ((type, list) in listenersByType) {
            if (type.isAssignableFrom(event.javaClass)) {
                synchronized(list) { result += list }
            }
        }
        result.sortWith(compareBy({ it.priority.order }, { it.id }))
        return result
    }

    private data class Subscription<E : Event>(
        val id: Long,
        val priority: EventPriority,
        val receiveCancelled: Boolean,
        val listener: suspend (Event) -> Unit,
    )
}
