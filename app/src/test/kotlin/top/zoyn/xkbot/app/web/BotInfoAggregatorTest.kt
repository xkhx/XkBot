package top.zoyn.xkbot.app.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.qqbot.QqPlatform
import top.zoyn.xkbot.protocol.onebot.ConnectionType
import top.zoyn.xkbot.protocol.onebot.OneBotConnectionInfo
import top.zoyn.xkbot.protocol.qqbot.QqConnectionInfo
import top.zoyn.xkbot.protocol.qqbot.QqReceiveMode

class BotInfoAggregatorTest {

    private val now = 1_000_000L

    private fun inbound(selfId: Long, n: Int, heartbeat: Long = now - 500) = OneBotConnectionInfo(
        sessionLabel = "reverse#$n@10.0.0.$n:5000",
        connectionType = ConnectionType.REVERSE,
        isConnected = true,
        botId = selfId,
        lastHeartbeatAtMs = heartbeat,
        canReconnect = true,
        profileId = "p-reverse",
        role = OneBotConnectionInfo.ROLE_INBOUND,
        listenerLabel = "reverse:0.0.0.0:8080:/onebot",
        remoteAddress = "10.0.0.$n:5000",
    )

    private fun idleListener() = OneBotConnectionInfo(
        sessionLabel = "reverse:0.0.0.0:8081:/onebot",
        connectionType = ConnectionType.REVERSE,
        isConnected = false,
        botId = null,
        lastHeartbeatAtMs = 0,
        canReconnect = false,
        profileId = "p-idle",
        role = OneBotConnectionInfo.ROLE_LISTENER,
    )

    private fun qq(mode: QqReceiveMode, botId: Long = 9001) = QqConnectionInfo(
        sessionLabel = "qq:app-1",
        receiveMode = mode,
        isConnected = true,
        botId = botId,
        lastHeartbeatAtMs = now - 2_000,
        canReconnect = mode == QqReceiveMode.WEBSOCKET,
        profileId = "p-qq",
    )

    private fun aggregator(
        oneBot: List<OneBotConnectionInfo>,
        qq: List<QqConnectionInfo>,
    ) = BotInfoAggregator(
        oneBotInfos = { oneBot },
        qqInfos = { qq },
        registeredBots = { emptyList() },
        now = { now },
    )

    @Test
    fun `同时包含 OneBot 多入站会话与 QQ 官方 Bot`() {
        val infos = aggregator(
            oneBot = listOf(idleListener(), inbound(111, 1), inbound(222, 2)),
            qq = listOf(qq(QqReceiveMode.WEBSOCKET)),
        ).infos()

        assertEquals(4, infos.size)
        val inbound = infos.filter { it.role == OneBotConnectionInfo.ROLE_INBOUND }
        assertEquals(setOf(111L, 222L), inbound.map { it.id }.toSet())
        assertTrue(inbound.all { it.listenerLabel == "reverse:0.0.0.0:8080:/onebot" })
        assertEquals("10.0.0.1:5000", inbound.first { it.id == 111L }.remoteAddress)

        val qqInfo = infos.single { it.id == 9001L }
        assertEquals("qq-ws", qqInfo.connectionType)
        assertEquals(QqPlatform.PLATFORM, qqInfo.platform)
        assertEquals("p-qq", qqInfo.profileId)
        assertTrue(qqInfo.canReconnect)
    }

    @Test
    fun `QQ webhook 模式的连接类型是 qq-webhook`() {
        val info = aggregator(emptyList(), listOf(qq(QqReceiveMode.WEBHOOK))).infos().single()
        assertEquals("qq-webhook", info.connectionType)
        assertFalse(info.canReconnect)
    }

    @Test
    fun `监听器占位排在账号之后且不带心跳`() {
        val infos = aggregator(
            oneBot = listOf(idleListener(), inbound(111, 1)),
            qq = emptyList(),
        ).infos()

        val last = infos.last()
        assertEquals(OneBotConnectionInfo.ROLE_LISTENER, last.role)
        assertEquals(0L, last.id)
        assertFalse(last.connected)
        assertNull(last.lastHeartbeatAgoMs)
    }

    @Test
    fun `心跳间隔按注入时钟计算`() {
        val info = aggregator(listOf(inbound(111, 1, heartbeat = now - 1_234)), emptyList()).infos().single()
        assertEquals(1_234L, info.lastHeartbeatAgoMs)
        assertEquals("reverse", info.connectionType)
    }

    @Test
    fun `没有任何连接时返回空（无已注册 Bot）`() {
        assertTrue(aggregator(emptyList(), emptyList()).infos().isEmpty())
    }
}