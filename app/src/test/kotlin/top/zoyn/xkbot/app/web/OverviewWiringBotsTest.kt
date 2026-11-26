package top.zoyn.xkbot.app.web

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import top.zoyn.xkbot.core.bot.BotRegistry
import top.zoyn.xkbot.core.scheduler.CoroutineScheduler
import top.zoyn.xkbot.web.event.EventHub
import top.zoyn.xkbot.web.service.BotInfo
import java.nio.file.Path

/** 总览 Bot 列表与 `/api/bots` 共用 [BotInfoAggregator]：QQ 官方 Bot、反向多会话都要出现在总览里。 */
class OverviewWiringBotsTest {

    @TempDir
    lateinit var dir: Path

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val now = 5_000_000L

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    private fun wiring(infos: () -> List<BotInfo>): OverviewWiring = OverviewWiring(
        eventHub = EventHub(),
        scope = scope,
        scheduler = CoroutineScheduler(scope),
        bots = BotRegistry(),
        dataDir = dir.resolve("data"),
        logsDir = dir.resolve("logs"),
        clock = { now },
    ).also { it.attachBotInfos(infos) }

    @Test
    fun overviewIncludesQqOfficialBotAndReverseSessions() {
        val infos = listOf(
            BotInfo(id = 111, platform = "qq", sessionLabel = "reverse#1@a", connectionType = "reverse", connected = true,
                lastHeartbeatAgoMs = 1_000, canReconnect = true, role = "inbound", listenerLabel = "reverse:0.0.0.0:8080:/onebot",
                profileId = "p-r", remoteAddress = "10.0.0.1:5000"),
            BotInfo(id = 222, platform = "qq", sessionLabel = "reverse#2@b", connectionType = "reverse", connected = true,
                role = "inbound", listenerLabel = "reverse:0.0.0.0:8080:/onebot", profileId = "p-r"),
            BotInfo(id = 9001, platform = "qq-official", sessionLabel = "qq:app-1", connectionType = "qq-ws", connected = true,
                canReconnect = true, profileId = "p-qq"),
        )
        val w = wiring { infos }
        try {
            val bots = w.overviewBots()
            assertEquals(3, bots.size)

            val qq = bots.single { it.selfId == 9001L }
            assertEquals("qq-ws", qq.connectionType)
            assertEquals("p-qq", qq.profileId)
            assertTrue(qq.connected)
            assertNull(qq.offlineSince)

            val inbound = bots.filter { it.role == "inbound" }
            assertEquals(setOf(111L, 222L), inbound.map { it.selfId }.toSet())
            val first = inbound.single { it.selfId == 111L }
            assertEquals("10.0.0.1:5000", first.remoteAddress)
            assertEquals("reverse:0.0.0.0:8080:/onebot", first.listenerLabel)
            // lastHeartbeatAgoMs 被还原成绝对时间
            assertEquals(now - 1_000, first.lastHeartbeatAt)
        } finally {
            w.close()
        }
    }

    @Test
    fun disconnectedQqBotGetsOfflineSince() {
        val infos = listOf(
            BotInfo(id = 9001, platform = "qq-official", sessionLabel = "qq:app-1", connectionType = "qq-webhook", connected = false),
        )
        val w = wiring { infos }
        try {
            val qq = w.overviewBots().single()
            assertEquals("qq-webhook", qq.connectionType)
            assertNotNull(qq.offlineSince)
        } finally {
            w.close()
        }
    }
}