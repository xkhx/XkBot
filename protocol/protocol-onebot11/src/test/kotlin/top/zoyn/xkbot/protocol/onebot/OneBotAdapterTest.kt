package top.zoyn.xkbot.protocol.onebot

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.core.bot.BotRegistry
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * 验证 [OneBotAdapter] 把多条 [OneBotConnection] 编排到 [BotRegistry]。
 *
 * 用 [FakeConnection] 替代真实 ws，直接 emit BotPresence 触发 adapter 内部协程。
 */
class OneBotAdapterTest {

    private val supervisor = SupervisorJob()
    private val scope = CoroutineScope(supervisor + Dispatchers.Default)
    private val eventBus = NoopEventBus
    private val registry = BotRegistry()

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun connectedRegistersBotIntoRegistry() = runBlocking {
        val conn = FakeConnection("fake#1")
        val adapter = OneBotAdapter(eventBus, scope, registry).attach(conn)
        adapter.start()
        // 等待 adapter 内部 observe 协程订阅 botFlow（SharedFlow replay=0，订阅之前的 emit 会丢）
        delay(80)

        conn.emitConnected(StubBot(id = 1234L))
        waitUntil(2.seconds) { registry.get(1234L) != null }

        assertNotNull(registry.get(1234L))
        assertEquals(1234L, registry.get(1234L)!!.id)
        adapter.stop()
    }

    @Test
    fun disconnectedUnregistersBot() = runBlocking {
        val conn = FakeConnection("fake#2")
        val adapter = OneBotAdapter(eventBus, scope, registry).attach(conn)
        adapter.start()
        delay(80)

        conn.emitConnected(StubBot(id = 5678L))
        waitUntil(2.seconds) { registry.get(5678L) != null }

        conn.emitDisconnected(5678L)
        waitUntil(2.seconds) { registry.get(5678L) == null }

        assertNull(registry.get(5678L))
        adapter.stop()
    }

    @Test
    fun multipleConnectionsBothRegister() = runBlocking {
        val a = FakeConnection("fake#a")
        val b = FakeConnection("fake#b")
        val adapter = OneBotAdapter(eventBus, scope, registry).attach(a).attach(b)
        adapter.start()
        delay(80)

        a.emitConnected(StubBot(id = 1L))
        b.emitConnected(StubBot(id = 2L))
        waitUntil(2.seconds) { registry.get(1L) != null && registry.get(2L) != null }

        assertEquals(2, registry.all().size)
        adapter.stop()
    }

    @Test
    fun disconnectedWithZeroIdLeavesRegistryAlone() = runBlocking {
        val conn = FakeConnection("fake#3")
        val adapter = OneBotAdapter(eventBus, scope, registry).attach(conn)
        adapter.start()
        delay(80)

        // 握手未完成就掉了 (botId=0)，不能误删 registry 里其它 bot
        registry.register(StubBot(id = 999L))
        conn.emitDisconnected(0L)
        delay(80)

        assertNotNull(registry.get(999L))
        adapter.stop()
    }

    @Test
    fun startWithoutConnectionsLogsButNoCrash() = runBlocking {
        val adapter = OneBotAdapter(eventBus, scope, registry)
        adapter.start()
        adapter.stop()
        // 没有连接也能干净启停
        assertEquals(0, registry.all().size)
    }

    @Test
    fun managedProfileIsExposedWithMetadataAndRemovedAtRuntime() = runBlocking {
        val adapter = OneBotAdapter(eventBus, scope, registry)
        adapter.addManagedProfile(
            OneBotManagedProfile.Forward(
                id = "bot-f",
                name = "生产",
                url = "ws://127.0.0.1:6700",
                accessToken = "token-value",
            ),
        )
        adapter.start()

        val info = adapter.connectionInfos().single()
        assertEquals("bot-f", info.profileId)
        assertEquals("生产", info.name)
        assertEquals(true, info.tokenConfigured)
        assertEquals("ws://127.0.0.1:6700", info.url)
        assertEquals(true, info.canReconnect)

        assertTrue(adapter.removeManagedProfile("bot-f"))
        assertEquals(0, adapter.connectionInfos().size)
        assertFalse(adapter.removeManagedProfile("bot-f"))
        adapter.stop()
    }

    @Test
    fun runtimeInstallRejectsDuplicateIdAndInvalidProfile() = runBlocking {
        val adapter = OneBotAdapter(eventBus, scope, registry)
        adapter.start()
        val profile = OneBotManagedProfile.Reverse(
            id = "bot-r",
            name = "反向",
            host = "127.0.0.1",
            port = 18080,
            path = "/onebot",
            accessToken = "",
        )
        assertEquals(false, profile.accessToken.isNotEmpty())
        // 端口占用可能失败；无论成败都不能留下重复 id
        runCatching { adapter.installManagedProfile(profile) }
        val duplicate = runCatching { adapter.installManagedProfile(profile) }
        assertTrue(duplicate.isFailure)
        adapter.stop()
    }

    // ---------------------------------------------------------------------
    // 测试辅助
    // ---------------------------------------------------------------------

    /** 通过反射把任意 [OneBotConnection] 注入到 adapter，用于绕开真实 ws。 */
    private fun OneBotAdapter.attach(conn: OneBotConnection): OneBotAdapter {
        val field = OneBotAdapter::class.java.getDeclaredField("connections").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val list = field.get(this) as MutableList<OneBotConnection>
        list += conn
        return this
    }

    private suspend fun waitUntil(timeout: Duration, predicate: () -> Boolean) {
        withTimeout(timeout) {
            while (!predicate()) delay(20)
        }
    }

    // ---------------------------------------------------------------------

    private class FakeConnection(override val sessionLabel: String) : OneBotConnection {
        // replay=16 让 emit 即使发生在 adapter.observe 协程订阅前也不丢
        private val flow = MutableSharedFlow<BotPresence>(replay = 16, extraBufferCapacity = 0)
        override val botFlow: Flow<BotPresence> = flow.asSharedFlow()
        override val connectionType: ConnectionType = ConnectionType.FORWARD
        override val isConnected: Boolean = false
        override val botId: Long? = null
        override val lastHeartbeatAtMs: Long = 0L
        override suspend fun start() = Unit
        override fun close() = Unit

        suspend fun emitConnected(bot: Bot) {
            flow.emit(BotPresence.Connected(bot, sessionLabel))
        }

        suspend fun emitDisconnected(botId: Long) {
            flow.emit(BotPresence.Disconnected(botId, sessionLabel))
        }
    }

    private class StubBot(override val id: Long) : Bot {
        override val platform: String = "test"
        override val client: BotClient = object : BotClient {
            override suspend fun sendPrivateMessage(userId: Long, message: Message) = MessageReceipt(null)
            override suspend fun sendGroupMessage(groupId: Long, message: Message) = MessageReceipt(null)
        }
    }

    private object NoopEventBus : EventBus {
        override fun <E : Event> subscribe(
            eventType: Class<E>,
            priority: EventPriority,
            listener: suspend (E) -> Unit,
        ): ListenerRegistration = ListenerRegistration { /* noop */ }

        override suspend fun publish(event: Event) = Unit
    }
}
