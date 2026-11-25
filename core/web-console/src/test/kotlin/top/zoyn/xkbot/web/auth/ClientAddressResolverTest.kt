package top.zoyn.xkbot.web.auth

import io.ktor.http.Headers
import io.ktor.http.headersOf
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ClientAddressResolverTest {

    private val local = ClientAddressResolver(trustedProxies = listOf("127.0.0.1", "::1"))

    private fun h(vararg pairs: Pair<String, String>): Headers =
        Headers.build { pairs.forEach { (k, v) -> append(k, v) } }

    @Test
    fun `未配置可信代理时忽略全部转发头`() {
        val r = ClientAddressResolver().resolve(
            "127.0.0.1:5000",
            h("X-Real-IP" to "203.0.113.9", "X-Forwarded-For" to "203.0.113.9", "X-Forwarded-Proto" to "https"),
            connectionIsTls = false,
        )
        assertEquals("127.0.0.1", r.ip)
        assertFalse(r.https)
        assertFalse(r.viaTrustedProxy)
        assertFalse(r.missingRealIpHeader)
    }

    @Test
    fun `不可信对端伪造 X-Real-IP 被忽略`() {
        val r = local.resolve("198.51.100.7:4433", h("X-Real-IP" to "1.1.1.1", "X-Forwarded-Proto" to "https"), false)
        assertEquals("198.51.100.7", r.ip)
        assertFalse(r.https, "不可信对端的 X-Forwarded-Proto 也不采信")
        assertFalse(r.viaTrustedProxy)
    }

    @Test
    fun `不可信对端伪造 X-Forwarded-For 被忽略`() {
        val xff = ClientAddressResolver(listOf("10.0.0.0/8"), "X-Forwarded-For")
        val r = xff.resolve("198.51.100.7:4433", h("X-Forwarded-For" to "1.1.1.1, 10.0.0.2"), false)
        assertEquals("198.51.100.7", r.ip)
    }

    @Test
    fun `连接本身 TLS 时 https 为 true`() {
        val r = ClientAddressResolver().resolve("198.51.100.7:4433", headersOf(), connectionIsTls = true)
        assertTrue(r.https)
    }

    @Test
    fun `可信对端读取 X-Real-IP 与 X-Forwarded-Proto`() {
        val r = local.resolve("127.0.0.1:5000", h("X-Real-IP" to " 203.0.113.9 ", "X-Forwarded-Proto" to "https"), false)
        assertEquals("203.0.113.9", r.ip)
        assertTrue(r.https)
        assertTrue(r.viaTrustedProxy)
        assertFalse(r.missingRealIpHeader)
    }

    @Test
    fun `X-Forwarded-Proto 取首值`() {
        val r = local.resolve("127.0.0.1:5000", h("X-Real-IP" to "203.0.113.9", "X-Forwarded-Proto" to "http, https"), false)
        assertFalse(r.https)
    }

    @Test
    fun `可信对端缺少真实 IP 头时回退并标记`() {
        val r = local.resolve("127.0.0.1:5000", headersOf(), false)
        assertEquals("127.0.0.1", r.ip)
        assertTrue(r.viaTrustedProxy)
        assertTrue(r.missingRealIpHeader)
    }

    @Test
    fun `真实 IP 头非法时回退并标记`() {
        for (bad in listOf("not-an-ip", "999.1.1.1", "1.2.3", "example.com", "1.2.3.4, 5.6.7.8", "")) {
            val r = local.resolve("127.0.0.1:5000", h("X-Real-IP" to bad), false)
            assertEquals("127.0.0.1", r.ip, "值 '$bad' 应回退对端地址")
            assertTrue(r.missingRealIpHeader, "值 '$bad' 应标记 missingRealIpHeader")
        }
    }

    @Test
    fun `多级 X-Forwarded-For 从右往左跳过可信地址`() {
        val xff = ClientAddressResolver(listOf("127.0.0.1", "10.0.0.0/8"), "x-forwarded-for")
        val r = xff.resolve(
            "127.0.0.1:5000",
            h("X-Forwarded-For" to "6.6.6.6, 203.0.113.9, 10.1.2.3"),
            false,
        )
        // 6.6.6.6 是客户端自己伪造的最左端，不能被采信
        assertEquals("203.0.113.9", r.ip)
        assertFalse(r.missingRealIpHeader)
    }

    @Test
    fun `多个 X-Forwarded-For 头合并处理`() {
        val xff = ClientAddressResolver(listOf("127.0.0.1", "10.0.0.0/8"), "X-Forwarded-For")
        val r = xff.resolve(
            "127.0.0.1:5000",
            h("X-Forwarded-For" to "6.6.6.6, 203.0.113.9", "X-Forwarded-For" to "10.0.0.1"),
            false,
        )
        assertEquals("203.0.113.9", r.ip)
    }

    @Test
    fun `X-Forwarded-For 链中遇到非法值回退`() {
        val xff = ClientAddressResolver(listOf("127.0.0.1"), "X-Forwarded-For")
        val r = xff.resolve("127.0.0.1:5000", h("X-Forwarded-For" to "203.0.113.9, garbage"), false)
        assertEquals("127.0.0.1", r.ip)
        assertTrue(r.missingRealIpHeader)
    }

    @Test
    fun `X-Forwarded-For 全部可信时取最左端`() {
        val xff = ClientAddressResolver(listOf("127.0.0.1", "10.0.0.0/8"), "X-Forwarded-For")
        val r = xff.resolve("127.0.0.1:5000", h("X-Forwarded-For" to "10.0.0.5, 10.0.0.6"), false)
        assertEquals("10.0.0.5", r.ip)
    }

    @Test
    fun `IPv6 对端与 IPv6 真实 IP`() {
        val r = local.resolve("[::1]:5000", h("X-Real-IP" to "2001:db8::42"), false)
        assertTrue(r.viaTrustedProxy)
        assertEquals("2001:db8::42", r.ip)

        val bracketed = local.resolve("[::1]:5000", h("X-Real-IP" to "[2001:db8::43]"), false)
        assertEquals("2001:db8::43", bracketed.ip)

        val untrusted = local.resolve("[2001:db8::99]:5000", h("X-Real-IP" to "1.1.1.1"), false)
        assertEquals("2001:db8::99", untrusted.ip)
        assertFalse(untrusted.viaTrustedProxy)
    }

    @Test
    fun `IPv6 CIDR 可信代理`() {
        val r = ClientAddressResolver(listOf("fd00::/8")).resolve("[fd00::1]:80", h("X-Real-IP" to "203.0.113.1"), false)
        assertEquals("203.0.113.1", r.ip)
    }

    @Test
    fun `自定义头名大小写不敏感读取`() {
        val r = ClientAddressResolver(listOf("127.0.0.1"), "CF-Connecting-IP")
            .resolve("127.0.0.1:1", h("cf-connecting-ip" to "203.0.113.5"), false)
        assertEquals("203.0.113.5", r.ip)
    }

    @Test
    fun `空白头名回退为 X-Real-IP`() {
        assertEquals("X-Real-IP", ClientAddressResolver(listOf("127.0.0.1"), "  ").clientIpHeader)
    }
}
