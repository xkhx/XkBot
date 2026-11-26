package top.zoyn.xkbot.protocol.onebot

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.websocket.close
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.core.bot.BotRegistry
import java.net.ServerSocket
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * 同一个反向 WS 监听器同时接入多个上游账号时，[OneBotAdapter.connectionInfos] 必须按会话展开。
 *
 * 用真实的 CIO 服务端 + OkHttp 客户端，各自带不同的 `X-Self-ID` 握手。
 */
class OneBotReverseMultiSessionTest {

    private val supervisor = SupervisorJob()
    private val scope = CoroutineScope(supervisor + Dispatchers.Default)
    private val registry = BotRegistry()
    private val client = HttpClient(OkHttp) { install(WebSockets) }

    @AfterEach
    fun tearDown() {
        client.close()
        scope.cancel()
    }

    @Test
    fun twoSelfIdsOnOneListenerExpandIntoTwoInboundSessions() = runBlocking {
        val port = freePort()
        val adapter = OneBotAdapter(NoopBus, scope, registry)
        adapter.start()
        adapter.installManagedProfile(
            OneBotManagedProfile.Reverse(
                id = "bot-r",
                name = "反向",
                host = "127.0.0.1",
                port = port,
                path = "/onebot",
                accessToken = "",
            ),
        )

        // 刚监听、还没有任何会话：只有一条 listener 占位
        waitUntil(5.seconds) { adapter.connectionInfos().singleOrNull()?.role == OneBotConnectionInfo.ROLE_LISTENER }
        val idle = adapter.connectionInfos().single()
        assertFalse(idle.isConnected)
        assertEquals(null, idle.botId)
        assertEquals("bot-r", idle.profileId)

        val a = connect(port, selfId = 111L)
        val b = connect(port, selfId = 222L)
        try {
            waitUntil(5.seconds) { inbound(adapter).size == 2 }
            val sessions = inbound(adapter)
            assertEquals(setOf(111L, 222L), sessions.map { it.botId }.toSet())
            assertTrue(sessions.all { it.isConnected && it.canReconnect })
            assertTrue(sessions.all { it.listenerLabel == idle.sessionLabel })
            assertTrue(sessions.all { it.profileId == "bot-r" })
            assertEquals(2, sessions.map { it.sessionLabel }.toSet().size)

            // 断开其中一条：剩 1 条 inbound
            a.close()
            waitUntil(5.seconds) { inbound(adapter).size == 1 }
            assertEquals(222L, inbound(adapter).single().botId)

            // 全部断开：退回 listener 占位
            b.close()
            waitUntil(5.seconds) { adapter.connectionInfos().singleOrNull()?.role == OneBotConnectionInfo.ROLE_LISTENER }
        } finally {
            runCatching { a.close() }
            runCatching { b.close() }
            adapter.stop()
        }
    }

    @Test
    fun reconnectByInboundLabelClosesOnlyThatSession() = runBlocking {
        val port = freePort()
        val adapter = OneBotAdapter(NoopBus, scope, registry)
        adapter.start()
        adapter.installManagedProfile(
            OneBotManagedProfile.Reverse(
                id = "bot-r2",
                name = "反向2",
                host = "127.0.0.1",
                port = port,
                path = "/onebot",
                accessToken = "",
            ),
        )
        waitUntil(5.seconds) { adapter.connectionInfos().isNotEmpty() }
        val listenerLabel = adapter.connectionInfos().single().sessionLabel

        val a = connect(port, selfId = 333L)
        val b = connect(port, selfId = 444L)
        try {
            waitUntil(5.seconds) { inbound(adapter).size == 2 }
            val target = inbound(adapter).single { it.botId == 333L }

            assertEquals(ReconnectResult.Success, adapter.reconnect(target.sessionLabel))
            waitUntil(5.seconds) { inbound(adapter).size == 1 }
            assertEquals(444L, inbound(adapter).single().botId)

            // 监听器本身不支持重连
            assertEquals(ReconnectResult.NotSupported, adapter.reconnect(listenerLabel))
        } finally {
            runCatching { a.close() }
            runCatching { b.close() }
            adapter.stop()
        }
    }

    // ---------------------------------------------------------------------

    private fun inbound(adapter: OneBotAdapter) =
        adapter.connectionInfos().filter { it.role == OneBotConnectionInfo.ROLE_INBOUND }

    private suspend fun connect(port: Int, selfId: Long): DefaultClientWebSocketSession =
        client.webSocketSession("ws://127.0.0.1:$port/onebot") {
            header("X-Self-ID", selfId.toString())
            header("X-Client-Role", "Universal")
        }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private suspend fun waitUntil(timeout: Duration, predicate: () -> Boolean) {
        withTimeout(timeout) {
            while (!predicate()) delay(20)
        }
    }

    private object NoopBus : EventBus {
        override fun <E : Event> subscribe(
            eventType: Class<E>,
            priority: EventPriority,
            listener: suspend (E) -> Unit,
        ): ListenerRegistration = ListenerRegistration { /* noop */ }

        override suspend fun publish(event: Event) = Unit
    }
}