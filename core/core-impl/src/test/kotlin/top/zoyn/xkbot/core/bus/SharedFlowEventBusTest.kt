package top.zoyn.xkbot.core.bus

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.event.CancellableEvent
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.PluginErrorEvent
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

    // ---------- 取消语义 ----------

    private data class FooCancellable(
        val payload: String,
        override val timestamp: Long = 0,
    ) : Event, CancellableEvent {
        @Volatile
        private var cancelledFlag: Boolean = false
        override val isCancelled: Boolean get() = cancelledFlag
        override fun cancel() {
            cancelledFlag = true
        }
    }

    @Test
    fun `cancelled event skips subsequent listeners by default`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val bus = SharedFlowEventBus(scope)
        val received = mutableListOf<String>()

        bus.subscribe<FooCancellable>(EventPriority.HIGHEST) { received += "highest"; it.cancel() }
        bus.subscribe<FooCancellable>(EventPriority.NORMAL) { received += "normal" }
        bus.subscribe<FooCancellable>(EventPriority.LOWEST) { received += "lowest" }
        bus.publish(FooCancellable("x"))
        scope.cancel()

        assertEquals(listOf("highest"), received)
    }

    @Test
    fun `receiveCancelled listener still receives cancelled event`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val bus = SharedFlowEventBus(scope)
        val received = mutableListOf<String>()

        bus.subscribe<FooCancellable>(EventPriority.HIGHEST) { received += "highest"; it.cancel() }
        bus.subscribe<FooCancellable>(EventPriority.LOWEST, receiveCancelled = true) { received += "observer" }
        bus.publish(FooCancellable("x"))
        scope.cancel()

        assertEquals(listOf("highest", "observer"), received)
    }

    @Test
    fun `listeners before cancellation are still called`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val bus = SharedFlowEventBus(scope)
        val received = mutableListOf<String>()

        bus.subscribe<FooCancellable>(EventPriority.HIGHEST) { received += "first" }
        bus.subscribe<FooCancellable>(EventPriority.HIGH) { received += "canceller"; it.cancel() }
        bus.subscribe<FooCancellable>(EventPriority.NORMAL) { received += "after" }
        bus.publish(FooCancellable("x"))
        scope.cancel()

        assertEquals(listOf("first", "canceller"), received)
    }

    @Test
    fun `uncancelled cancellable event reaches every listener`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val bus = SharedFlowEventBus(scope)
        val received = mutableListOf<String>()

        bus.subscribe<FooCancellable>(EventPriority.HIGHEST) { received += "highest" }
        bus.subscribe<FooCancellable>(EventPriority.NORMAL) { received += "normal" }
        bus.publish(FooCancellable("x"))
        scope.cancel()

        assertEquals(listOf("highest", "normal"), received)
    }

    @Test
    fun `cancellation is per event instance`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val bus = SharedFlowEventBus(scope)
        var hits = 0
        val cancelled = FooCancellable("a").also { it.cancel() }

        bus.subscribe<FooCancellable> { hits += 1 }
        bus.publish(cancelled)
        bus.publish(FooCancellable("b"))
        scope.cancel()

        assertEquals(1, hits)
    }

    @Test
    fun `skip cancelled does not publish PluginErrorEvent`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val bus = SharedFlowEventBus(scope)
        var errors = 0

        bus.subscribe<PluginErrorEvent> { errors += 1 }
        bus.subscribe<FooCancellable>(EventPriority.HIGHEST) { it.cancel() }
        bus.publish(FooCancellable("x"))
        scope.cancel()

        assertEquals(0, errors)
    }
}
