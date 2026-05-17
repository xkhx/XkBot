package top.zoyn.xkbot.api.lifecycle

import top.zoyn.xkbot.api.event.Event

/** 框架运行时生命周期。 */
public enum class LifecycleState {
    STARTING, ONLINE, STOPPING, STOPPED;
}

/** 生命周期变更事件。 */
public data class LifecycleEvent(
    public val state: LifecycleState,
    override val timestamp: Long = System.currentTimeMillis(),
) : Event
