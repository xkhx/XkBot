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

    public fun <E : Event> subscribe(
        eventType: Class<E>,
        priority: EventPriority = EventPriority.NORMAL,
        listener: suspend (E) -> Unit,
    ): ListenerRegistration

    public suspend fun publish(event: Event)
}

/** 基于 reified 泛型的便捷订阅。 */
public inline fun <reified E : Event> EventBus.subscribe(
    priority: EventPriority = EventPriority.NORMAL,
    noinline listener: suspend (E) -> Unit,
): ListenerRegistration = subscribe(E::class.java, priority, listener)
