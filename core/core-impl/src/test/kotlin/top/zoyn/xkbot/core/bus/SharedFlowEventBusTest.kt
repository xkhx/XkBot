package top.zoyn.xkbot.core.bus

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.subscribe

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

class SharedFlowEventBusTest {

    private data class FooEvent(val payload: String, override val timestamp: Long = 0) : Event

    @Test
    fun `dispatches in priority order`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val bus = SharedFlowEventBus(scope)
        val received = mutableListOf<String>()

        bus.subscribe<FooEvent>(EventPriority.LOW) { received += "low:" + it.payload }
        bus.subscribe<FooEvent>(EventPriority.HIGH) { received += "high:" + it.payload }
        bus.subscribe<FooEvent>(EventPriority.NORMAL) { received += "normal:" + it.payload }

        bus.publish(FooEvent("X"))
        scope.cancel()

        assertEquals(listOf("high:X", "normal:X", "low:X"), received)
    }

    @Test
    fun `unregister removes listener`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val bus = SharedFlowEventBus(scope)
        var hits = 0

        val reg = bus.subscribe<FooEvent> { hits += 1 }
        bus.publish(FooEvent("a"))
        reg.unregister()
        bus.publish(FooEvent("b"))
        scope.cancel()

        assertEquals(1, hits)
    }

    @Test
    fun `listener exception does not break others`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val bus = SharedFlowEventBus(scope)
        var hits = 0
        bus.subscribe<FooEvent> { error("boom") }
        bus.subscribe<FooEvent> { hits += 1 }
        bus.publish(FooEvent("x"))
        scope.cancel()
        assertEquals(1, hits)
    }
}
