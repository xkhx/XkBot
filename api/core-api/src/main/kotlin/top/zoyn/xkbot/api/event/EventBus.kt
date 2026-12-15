package top.zoyn.xkbot.api.event

/** 监听器优先级，数值越小越先执行。 */
public enum class EventPriority(public val order: Int) {
    HIGHEST(-200), HIGH(-100), NORMAL(0), LOW(100), LOWEST(200);
}

/** 事件订阅注册句柄；调用 [unregister] 后监听器不再接收事件。 */
public fun interface ListenerRegistration {
    public fun unregister()
}

/**
 * 事件总线。
 *
 * 实现见 `core-impl` 模块的 `SharedFlowEventBus`。
 */
public interface EventBus {

    /**
     * 订阅事件。等价于 `receiveCancelled = false`：事件被前序监听器取消后不再收到。
     */
    public fun <E : Event> subscribe(
        eventType: Class<E>,
        priority: EventPriority = EventPriority.NORMAL,
        listener: suspend (E) -> Unit,
    ): ListenerRegistration

    /**
     * 带取消可见性的订阅。
     *
     * [CancellableEvent] 被前序监听器 [CancellableEvent.cancel] 后：
     * - [receiveCancelled] = false（默认）：本监听器不再被调用；
     * - [receiveCancelled] = true：照常收到，用于统计 / 日志 / 命令分发等必须看到全部事件的监听器。
     *
     * 接口的默认实现忽略 [receiveCancelled]（兼容自定义实现）；`SharedFlowEventBus` 覆盖实现该语义。
     */
    public fun <E : Event> subscribe(
        eventType: Class<E>,
        priority: EventPriority,
        receiveCancelled: Boolean,
        listener: suspend (E) -> Unit,
    ): ListenerRegistration = subscribe(eventType, priority, listener)

    public suspend fun publish(event: Event)
}

/**
 * 基于 reified 泛型的便捷订阅。
 *
 * [receiveCancelled] = true 时，事件被取消后仍会收到（统计、日志、命令分发等用）。
 */
public inline fun <reified E : Event> EventBus.subscribe(
    priority: EventPriority = EventPriority.NORMAL,
    receiveCancelled: Boolean = false,
    noinline listener: suspend (E) -> Unit,
): ListenerRegistration = subscribe(E::class.java, priority, receiveCancelled, listener)
