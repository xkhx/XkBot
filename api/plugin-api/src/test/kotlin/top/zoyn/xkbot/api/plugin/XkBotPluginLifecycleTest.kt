package top.zoyn.xkbot.api.plugin

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration

/**
 * 验证 [XkBotPlugin] 新生命周期与资源自动回收契约：
 * - 框架先 [XkBotPlugin.injectContext] → 再调 [XkBotPlugin.onLoad]
 * - [XkBotPlugin.onEnable] 内通过基类 helper 注册资源会被 [PluginResourceScope.track]
 * - disable 阶段 [PluginResourceScope.closeAll] 自动注销资源（LIFO + 失败隔离）
 */
class XkBotPluginLifecycleTest {

    @Test
    fun `injectContext 后 onLoad onEnable 都可见 context`() = runBlocking {
        val log = mutableListOf<String>()
        val plugin = object : XkBotPlugin() {
            override suspend fun onLoad() { log += "load:${description.id}" }
            override suspend fun onEnable() { log += "enable:${description.id}" }
            override suspend fun onDisable() { log += "disable:${description.id}" }
        }

        plugin.injectContext(StubPluginContext())
        plugin.onLoad()
        plugin.onEnable()
        plugin.onDisable()

        assertEquals(listOf("load:stub", "enable:stub", "disable:stub"), log)
    }

    @Test
    fun `通过 commands helper 注册的命令在 closeAll 时统一注销`() = runBlocking {
        // 用一个能记录注册 / 取消的 mock CommandRegistry
        val registered = mutableListOf<String>()
        val unregistered = mutableListOf<String>()

        val mockCtx = object : PluginContext by StubPluginContext() {
            override val commands: top.zoyn.xkbot.api.command.CommandRegistry =
                object : top.zoyn.xkbot.api.command.CommandRegistry {
                    override fun dispatcher() = com.mojang.brigadier.CommandDispatcher<top.zoyn.xkbot.api.command.CommandSource>()
                    override fun register(node: com.mojang.brigadier.tree.LiteralCommandNode<top.zoyn.xkbot.api.command.CommandSource>): AutoCloseable {
                        registered += node.name
                        return AutoCloseable { unregistered += node.name }
                    }
                    override suspend fun execute(payload: String, source: top.zoyn.xkbot.api.command.CommandSource) =
                        top.zoyn.xkbot.api.command.ExecuteResult.NotMatched
                }
        }

        val plugin = object : XkBotPlugin() {
            override suspend fun onEnable() {
                commands("ping") { /* 空 DSL，仅验证注册 */ }
                commands("status") { /* */ }
            }
        }
        plugin.injectContext(mockCtx)
        plugin.onEnable()

        assertEquals(listOf("ping", "status"), registered)
        assertEquals(emptyList<String>(), unregistered)

        // 模拟框架的 disable：先 onDisable，再 closeAll
        plugin.onDisable()
        plugin.resourceScope.closeAll()

        // LIFO：status 先关、ping 后关
        assertEquals(listOf("status", "ping"), unregistered)
    }

    @Test
    fun `事件订阅同样在 closeAll 时取消`() = runBlocking {
        val unregisteredCount = java.util.concurrent.atomic.AtomicInteger(0)
        val mockCtx = object : PluginContext by StubPluginContext() {
            override val eventBus: top.zoyn.xkbot.api.event.EventBus =
                object : top.zoyn.xkbot.api.event.EventBus {
                    override fun <E : top.zoyn.xkbot.api.event.Event> subscribe(
                        eventType: Class<E>,
                        priority: top.zoyn.xkbot.api.event.EventPriority,
                        listener: suspend (E) -> Unit,
                    ): top.zoyn.xkbot.api.event.ListenerRegistration {
                        return top.zoyn.xkbot.api.event.ListenerRegistration {
                            unregisteredCount.incrementAndGet()
                        }
                    }
                    override suspend fun publish(event: top.zoyn.xkbot.api.event.Event) = Unit
                }
        }

        val plugin = object : XkBotPlugin() {
            override suspend fun onEnable() {
                on<top.zoyn.xkbot.api.event.Event> { /* no-op */ }
                on<top.zoyn.xkbot.api.event.Event> { /* no-op */ }
            }
        }
        plugin.injectContext(mockCtx)
        plugin.onEnable()

        assertEquals(0, unregisteredCount.get())
        plugin.resourceScope.closeAll()
        assertEquals(2, unregisteredCount.get(), "两次事件订阅应都被取消")
    }

    @Test
    fun `资源关闭顺序为 LIFO 且单个失败不阻断后续`() {
        val scope = PluginResourceScope("p")
        val log = mutableListOf<String>()
        scope.track(AutoCloseable { log += "first" })
        scope.track(AutoCloseable { throw IllegalStateException("middle boom") })
        scope.track(AutoCloseable { log += "last" })

        scope.closeAll()
        assertEquals(listOf("last", "first"), log)
        assertEquals(0, scope.size())
    }

    @Test
    fun `XkBotPlugin onLoad 默认空实现 不抛错`() = runBlocking {
        val plugin = object : XkBotPlugin() {}
        plugin.injectContext(StubPluginContext())
        plugin.onLoad()  // 默认 no-op
        plugin.onEnable() // 默认 no-op
        plugin.onDisable() // 默认 no-op
        assertTrue(true)
    }

    @Test
    fun `on 把 receiveCancelled 透传给事件总线，默认 false`() = runBlocking {
        val seen = mutableListOf<Boolean>()
        val mockCtx = object : PluginContext by StubPluginContext() {
            override val eventBus: EventBus = object : EventBus {
                override fun <E : Event> subscribe(
                    eventType: Class<E>,
                    priority: EventPriority,
                    listener: suspend (E) -> Unit,
                ): ListenerRegistration = ListenerRegistration { /* no-op */ }

                override fun <E : Event> subscribe(
                    eventType: Class<E>,
                    priority: EventPriority,
                    receiveCancelled: Boolean,
                    listener: suspend (E) -> Unit,
                ): ListenerRegistration {
                    seen += receiveCancelled
                    return ListenerRegistration { /* no-op */ }
                }

                override suspend fun publish(event: Event) = Unit
            }
        }

        val plugin = object : XkBotPlugin() {
            override suspend fun onEnable() {
                on<Event> { /* 默认 receiveCancelled = false */ }
                on<Event>(receiveCancelled = true) { /* 观测方 */ }
                on<Event>(receiveCancelled = true, filter = { true }) { /* 带过滤的观测方 */ }
                on<Event>(EventPriority.LOWEST, receiveCancelled = true) { /* 显式优先级 */ }
            }
        }
        plugin.injectContext(mockCtx)
        plugin.onEnable()

        assertEquals(listOf(false, true, true, true), seen)
    }
}
