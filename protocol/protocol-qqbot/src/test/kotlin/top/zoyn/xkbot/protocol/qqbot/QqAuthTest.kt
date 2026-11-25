package top.zoyn.xkbot.protocol.qqbot

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.BotActionException

class QqAuthTest {

    private fun jsonHeaders() = headersOf("Content-Type", ContentType.Application.Json.toString())

    @Test
    fun `首次获取 token 后命中缓存 不重复请求`() = runBlocking {
        var calls = 0
        val engine = MockEngine { _ ->
            calls++
            respond(
                content = """{"access_token":"TOKEN1","expires_in":"7200"}""",
                status = HttpStatusCode.OK,
                headers = jsonHeaders(),
            )
        }
        val auth = QqAuth("123", "secret", HttpClient(engine))

        assertEquals("TOKEN1", auth.token())
        assertEquals("TOKEN1", auth.token())
        assertEquals(1, calls)
    }

    @Test
    fun `剩余有效期不足时重新获取`() = runBlocking {
        var calls = 0
        var now = 0L
        val engine = MockEngine { _ ->
            calls++
            respond(
                content = """{"access_token":"TOKEN$calls","expires_in":"7200"}""",
                status = HttpStatusCode.OK,
                headers = jsonHeaders(),
            )
        }
        val auth = QqAuth("123", "secret", HttpClient(engine), clock = { now })

        assertEquals("TOKEN1", auth.token())
        // 7200s - 300s 提前量 = 6900s 之后才应刷新
        now = 6_899_000L
        assertEquals("TOKEN1", auth.token())
        now = 6_901_000L
        assertEquals("TOKEN2", auth.token())
        assertEquals(2, calls)
    }

    @Test
    fun `invalidate 后重新获取`() = runBlocking {
        var calls = 0
        val engine = MockEngine { _ ->
            calls++
            respond(
                content = """{"access_token":"TOKEN$calls","expires_in":"7200"}""",
                status = HttpStatusCode.OK,
                headers = jsonHeaders(),
            )
        }
        val auth = QqAuth("123", "secret", HttpClient(engine))

        auth.token()
        auth.invalidate()
        auth.token()
        assertEquals(2, calls)
    }

    @Test
    fun `expires_in 为数字时也能解析`() = runBlocking {
        val engine = MockEngine { _ ->
            respond(
                content = """{"access_token":"TOKEN","expires_in":7200}""",
                status = HttpStatusCode.OK,
                headers = jsonHeaders(),
            )
        }
        assertEquals("TOKEN", QqAuth("123", "secret", HttpClient(engine)).token())
    }

    @Test
    fun `错误码翻译为中文原因`() {
        val engine = MockEngine { _ ->
            respond(
                content = """{"code":100016,"message":"appid or secret invalid"}""",
                status = HttpStatusCode.OK,
                headers = jsonHeaders(),
            )
        }
        val auth = QqAuth("123", "bad-secret", HttpClient(engine))

        val error = assertThrows(BotActionException::class.java) {
            runBlocking { auth.token() }
        }
        assertTrue(error.wording?.contains("AppID 或 AppSecret 不正确") == true, "实际: ${error.wording}")
        assertEquals("100016", error.retcode)
    }

    @Test
    fun `缺少 access_token 字段时报错`() {
        val engine = MockEngine { _ ->
            respond(content = """{"expires_in":"7200"}""", status = HttpStatusCode.OK, headers = jsonHeaders())
        }
        val auth = QqAuth("123", "secret", HttpClient(engine))

        val error = assertThrows(BotActionException::class.java) {
            runBlocking { auth.token() }
        }
        assertTrue(error.message!!.contains("缺少 access_token"))
    }
}
