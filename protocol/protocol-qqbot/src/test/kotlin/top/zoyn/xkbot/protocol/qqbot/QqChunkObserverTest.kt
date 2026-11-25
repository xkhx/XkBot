package top.zoyn.xkbot.protocol.qqbot

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.BotActionException
import top.zoyn.xkbot.api.bot.MessageSendObserver
import top.zoyn.xkbot.api.bot.SendResultStatus
import top.zoyn.xkbot.api.bot.SentMessage
import top.zoyn.xkbot.api.message.message
import top.zoyn.xkbot.api.qqbot.QqIdKind
import top.zoyn.xkbot.api.qqbot.QqIdRecord
import top.zoyn.xkbot.api.qqbot.QqIdStore
import top.zoyn.xkbot.api.qqbot.QqPlatform

/**
 * 出站分片上报（引导案例 T10 的协议侧合同）。
 *
 * 官方一次调用只返回首个 `message_id`，因此历史必须按物理分片逐条上报：
 * 成功片记 `CONFIRMED`，失败片不得伪造记录，失败后的分片根本不会再发。
 */
class QqChunkObserverTest {

    private val appId = "102030405"
    private val groupOpenId = "GOPENID"
    private val groupId = QqPlatform.GROUP_ID_BASE

    private class FakeStore : QqIdStore {
        private val records = mutableListOf<QqIdRecord>()

        override suspend fun get(appId: String, kind: QqIdKind, openId: String): QqIdRecord? =
            records.firstOrNull { it.appId == appId && it.kind == kind && it.openId == openId }

        override suspend fun getByMappedId(appId: String, kind: QqIdKind, mappedId: Long): QqIdRecord? =
            records.firstOrNull { it.appId == appId && it.kind == kind && it.mappedId == mappedId }

        override suspend fun upsert(
            appId: String,
            kind: QqIdKind,
            openId: String,
            unionOpenId: String?,
            nickname: String?,
        ): QqIdRecord {
            get(appId, kind, openId)?.let { return it }
            val base = if (kind == QqIdKind.USER) QqPlatform.USER_ID_BASE else QqPlatform.GROUP_ID_BASE
            val record = QqIdRecord(appId, kind, openId, base + records.count { it.kind == kind }, unionOpenId, nickname, 1, 1)
            records += record
            return record
        }

        override suspend fun list(appId: String, kind: QqIdKind, limit: Int): List<QqIdRecord> =
            records.filter { it.appId == appId && it.kind == kind }.take(limit)
    }

    /**
     * @param failOnAttempt 第几次 `/messages` 调用返回业务失败（1 起）；null 表示全部成功
     */
    private fun client(
        failOnAttempt: Int?,
        events: MutableList<SentMessage>,
        delayMillis: Long = 0,
    ): QqBotClient = runBlocking {
        val mapper = QqIdMapper(FakeStore())
        mapper.resolveGroup(appId, groupOpenId)
        var attempts = 0
        val engine = MockEngine { request: HttpRequestData ->
            if (delayMillis > 0) kotlinx.coroutines.delay(delayMillis)
            val path = request.url.encodedPath
            when {
                path.endsWith("/app/getAppAccessToken") -> respond(
                    content = """{"access_token":"T","expires_in":"7200"}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf("Content-Type", ContentType.Application.Json.toString()),
                )
                path.endsWith("/files") -> respond(
                    content = """{"file_info":"FILEINFO"}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf("Content-Type", ContentType.Application.Json.toString()),
                )
                path.contains("/messages") -> {
                    attempts++
                    if (failOnAttempt != null && attempts == failOnAttempt) {
                        respond(
                            content = """{"code":40054005,"message":"send failed"}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf("Content-Type", ContentType.Application.Json.toString()),
                        )
                    } else {
                        respond(
                            content = """{"id":"MSG$attempts","timestamp":"2026-01-01T00:00:00+08:00"}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf("Content-Type", ContentType.Application.Json.toString()),
                        )
                    }
                }
                else -> respond(
                    content = "{}",
                    status = HttpStatusCode.OK,
                    headers = headersOf("Content-Type", ContentType.Application.Json.toString()),
                )
            }
        }
        val http = HttpClient(engine)
        val profile = QqBotProfile(
            id = "p1",
            name = "测试",
            appId = appId,
            clientSecret = "secret",
            allowActiveMessage = true,
        )
        QqBotClient(
            profile = profile,
            api = QqOpenApi(QqAuth(appId, "secret", http), http),
            mapper = mapper,
            messageObserver = MessageSendObserver { events += it },
        )
    }

    /** 三个媒体段 → 三个物理分片（官方一条消息只允许一个媒体）。用 URL 媒体，避免读本地文件。 */
    private fun threeChunks() = top.zoyn.xkbot.api.message.Message(
        listOf(
            top.zoyn.xkbot.api.message.MessageSegment.Image(file = "https://example.com/a.png"),
            top.zoyn.xkbot.api.message.MessageSegment.Image(file = "https://example.com/b.png"),
            top.zoyn.xkbot.api.message.MessageSegment.Image(file = "https://example.com/c.png"),
        ),
    )

    @Test
    fun `三片全部成功时按片上报 每片都带序号与总数`() = runBlocking {
        val events = mutableListOf<SentMessage>()
        client(failOnAttempt = null, events = events).sendGroupMessage(groupId, threeChunks())

        assertEquals(3, events.size)
        assertEquals(listOf(0, 1, 2), events.map { it.chunkIndex })
        assertEquals(listOf(3, 3, 3), events.map { it.chunkTotal })
        events.forEach {
            assertEquals("qq_group_message", it.action)
            assertEquals("group", it.conversationType)
            assertEquals(SendResultStatus.CONFIRMED, it.status)
            assertEquals(groupId.toString(), it.conversationId)
        }
        // 每个成功分片都带自己的平台消息 ID
        assertEquals(listOf("MSG1", "MSG2", "MSG3"), events.map { it.messageId })
    }

    @Test
    fun `第二片失败时只上报第一片 失败片与后续片都不伪造`() = runBlocking {
        val events = mutableListOf<SentMessage>()
        val client = client(failOnAttempt = 2, events = events)

        assertThrows(BotActionException::class.java) {
            runBlocking { client.sendGroupMessage(groupId, threeChunks()) }
        }

        // 第一片确认；第二片是明确的业务失败，按 FAILED 上报（只用于诊断，不写入历史）；第三片根本没发
        assertEquals(2, events.size, "确认片与失败片各一条，未发送的第三片不能上报")
        val first = events[0]
        assertEquals(0, first.chunkIndex)
        assertEquals(3, first.chunkTotal)
        assertEquals(SendResultStatus.CONFIRMED, first.status)
        assertNotNull(first.messageId)

        val second = events[1]
        assertEquals(1, second.chunkIndex)
        assertEquals(3, second.chunkTotal)
        assertEquals(SendResultStatus.FAILED, second.status)
        assertEquals(null, second.messageId)
    }

    @Test
    fun `发送超时按未知上报这一片 不猜成功也不猜失败`() = runBlocking {
        val events = mutableListOf<SentMessage>()
        val client = client(failOnAttempt = null, events = events, delayMillis = 10_000)

        // 接口层把超时包成 BotActionException(status=network_error)，据此上报"未知"
        org.junit.jupiter.api.assertThrows<BotActionException> {
            runBlocking {
                kotlinx.coroutines.withTimeout(60) {
                    client.sendGroupMessage(groupId, top.zoyn.xkbot.api.message.Message.text("超时"))
                }
            }
        }

        val event = events.single()
        assertEquals(SendResultStatus.UNKNOWN, event.status)
        assertEquals(null, event.messageId)
        assertEquals(0, event.chunkIndex)
        assertEquals(1, event.chunkTotal)
    }
}
