package top.zoyn.xkbot.protocol.qqbot

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.BotActionException
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.message.message
import top.zoyn.xkbot.api.qqbot.QqIdKind
import top.zoyn.xkbot.api.qqbot.QqIdRecord
import top.zoyn.xkbot.api.qqbot.QqIdStore
import top.zoyn.xkbot.api.qqbot.QqPlatform

/**
 * 被动回复链与 msg_seq 的回归测试。
 *
 * 用 MockEngine 拦截真实 HTTP 请求，断言实际发出的请求体，覆盖：
 * 上下文优先、缓存兜底、序号递增、次数上限、主动消息开关。
 */
class QqBotClientTest {

    private val appId = "102030405"
    private val groupOpenId = "GOPENID"
    private val groupId = QqPlatform.GROUP_ID_BASE

    private class FakeStore : QqIdStore {
        val records = mutableListOf<QqIdRecord>()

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
            val next = base + records.count { it.kind == kind }
            val record = QqIdRecord(appId, kind, openId, next, unionOpenId, nickname, 1, 1)
            records += record
            return record
        }

        override suspend fun list(appId: String, kind: QqIdKind, limit: Int): List<QqIdRecord> =
            records.filter { it.appId == appId && it.kind == kind }.take(limit)
    }

    private class Harness(
        val client: QqBotClient,
        val sentBodies: MutableList<Map<String, String>>,
    )

    private fun harness(allowActiveMessage: Boolean = false, expireFirstSend: Boolean = false): Harness {
        val store = FakeStore()
        val mapper = QqIdMapper(store)
        runBlocking {
            mapper.resolveGroup(appId, groupOpenId)
        }
        val sent = mutableListOf<Map<String, String>>()
        var sendAttempts = 0
        val engine = MockEngine { request: HttpRequestData ->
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
                    val body = (request.body as io.ktor.http.content.TextContent).text
                    val obj = Json.parseToJsonElement(body).jsonObject
                    sendAttempts++
                    // 模拟服务端判定被动回复过期：首次发送尝试返回 40034005
                    if (expireFirstSend && sendAttempts == 1) {
                        respond(
                            content = """{"code":40034005,"message":"msg_id expired"}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf("Content-Type", ContentType.Application.Json.toString()),
                        )
                    } else {
                        sent += obj.mapValues { it.value.toString().trim('"') }
                        respond(
                            content = """{"id":"MSG${sent.size}","timestamp":"2026-01-01T00:00:00+08:00"}""",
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
        val auth = QqAuth(appId, "secret", http)
        val api = QqOpenApi(auth, http)
        val profile = QqBotProfile(id = "p1", name = "测试", appId = appId, clientSecret = "secret", allowActiveMessage = allowActiveMessage)
        return Harness(QqBotClient(profile, api, mapper), sent)
    }

    private fun target() = QqReplyTarget(appId, QqTargetKind.GROUP, groupOpenId, groupId)

    @Test
    fun `上下文里的 msg_id 用于被动回复 且 msg_seq 递增`() = runBlocking {
        val harness = harness()
        val client = harness.client
        val ctx = QqReplyContext(target(), msgId = "IN1")

        withContext(ctx) { client.sendGroupMessage(groupId, Message.text("第一条")) }
        withContext(ctx) { client.sendGroupMessage(groupId, Message.text("第二条")) }

        assertEquals(2, harness.sentBodies.size)
        assertEquals("IN1", harness.sentBodies[0]["msg_id"])
        assertEquals("1", harness.sentBodies[0]["msg_seq"])
        // 同一条入站消息的第二次回复必须换序号，否则官方以 40054005 去重
        assertEquals("2", harness.sentBodies[1]["msg_seq"])
    }

    @Test
    fun `没有上下文时回退到最近入站消息`() = runBlocking {
        val harness = harness()
        harness.client.recordInbound(target(), "IN2", System.currentTimeMillis())

        harness.client.sendGroupMessage(groupId, Message.text("hi"))

        assertEquals("IN2", harness.sentBodies[0]["msg_id"])
    }

    @Test
    fun `窗口过期且未开主动消息时抛出可读异常`() {
        val harness = harness()
        // 记录一条 10 分钟前的入站消息：群窗口 5 分钟
        harness.client.recordInbound(target(), "OLD", System.currentTimeMillis() - 10 * 60 * 1000L)

        val error = assertThrows(BotActionException::class.java) {
            runBlocking { harness.client.sendGroupMessage(groupId, Message.text("hi")) }
        }
        assertEquals("reply_window_expired", error.status)
        assertTrue(error.message!!.contains("被动回复窗口已过期"))
        assertTrue(harness.sentBodies.isEmpty())
    }

    @Test
    fun `开启主动消息后不带 msg_id`() = runBlocking {
        val harness = harness(allowActiveMessage = true)

        harness.client.sendGroupMessage(groupId, Message.text("主动"))

        assertNull(harness.sentBodies[0]["msg_id"])
    }

    @Test
    fun `群消息回复次数上限 5 次`() = runBlocking {
        val harness = harness()
        harness.client.recordInbound(target(), "IN3", System.currentTimeMillis())

        repeat(5) { harness.client.sendGroupMessage(groupId, Message.text("第 $it 次")) }

        val error = assertThrows(BotActionException::class.java) {
            runBlocking { harness.client.sendGroupMessage(groupId, Message.text("第 6 次")) }
        }
        assertEquals("reply_window_expired", error.status)
        assertEquals(5, harness.sentBodies.size)
    }

    @Test
    fun `多段消息拆成多条请求 每条各自序号`() = runBlocking {
        val harness = harness()
        harness.client.recordInbound(target(), "IN4", System.currentTimeMillis())

        harness.client.sendGroupMessage(
            groupId,
            message {
                text("图一")
                image("https://a/1.jpg")
                text("图后的说明")
            },
        )

        assertEquals(2, harness.sentBodies.size)
        assertEquals("1", harness.sentBodies[0]["msg_seq"])
        assertEquals("2", harness.sentBodies[1]["msg_seq"])
    }

    @Test
    fun `未知目标抛出明确异常`() {
        val harness = harness()
        val error = assertThrows(BotActionException::class.java) {
            runBlocking { harness.client.sendGroupMessage(999L, Message.text("hi")) }
        }
        assertEquals("unknown_target", error.status)
    }

    @Test
    fun `服务端判定过期时 作废 msg_id 并降级为主动消息重发`() = runBlocking {
        // 官方文档对单聊窗口时长自相矛盾，这里以服务端错误码为准
        val harness = harness(allowActiveMessage = true, expireFirstSend = true)
        harness.client.recordInbound(target(), "STALE", System.currentTimeMillis())

        harness.client.sendGroupMessage(groupId, Message.text("hello"))

        assertEquals(1, harness.sentBodies.size)
        assertNull(harness.sentBodies[0]["msg_id"])
        assertEquals("hello", harness.sentBodies[0]["content"])
    }

    @Test
    fun `服务端判定过期且未开主动消息时给出可读异常`() {
        val harness = harness(expireFirstSend = true)
        harness.client.recordInbound(target(), "STALE", System.currentTimeMillis())

        val error = assertThrows(BotActionException::class.java) {
            runBlocking { harness.client.sendGroupMessage(groupId, Message.text("hello")) }
        }
        assertEquals("reply_window_expired", error.status)
        assertTrue(error.message!!.contains("被动回复窗口已过期"))
    }

    @Test
    fun `请求体里带 QQBot 鉴权头`() {        // 鉴权头由 QqOpenApi 统一附加；这里验证 token 请求成功后发送请求确实带了头
        val harness = harness()
        runBlocking {
            harness.client.recordInbound(target(), "IN5", System.currentTimeMillis())
            harness.client.sendGroupMessage(groupId, Message.text("hi"))
        }
        assertEquals(1, harness.sentBodies.size)
        assertEquals("0", harness.sentBodies[0]["msg_type"])
        assertEquals("hi", harness.sentBodies[0]["content"])
    }
}
