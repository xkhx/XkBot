package top.zoyn.xkbot.web.auth

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.web.service.DeploymentStats

class OriginPolicyTest {
    @Test
    fun `配置 public-url 时提示期望值与实际值`() {
        val policy = OriginPolicy("https://Bot.Example.com/console")
        assertFalse(policy.isAllowed("http://evil.test", "bot.example.com"))
        assertEquals(
            "Origin 不匹配：期望 https://bot.example.com，实际 http://evil.test",
            policy.mismatchMessage("http://evil.test", "bot.example.com"),
        )
    }

    @Test
    fun `未配置 public-url 时按 Host 头给出期望值并提示`() {
        val policy = OriginPolicy()
        assertFalse(policy.isAllowed("https://bot.example.com", "127.0.0.1:8080"))
        val msg = policy.mismatchMessage("https://bot.example.com", "127.0.0.1:8080")
        assertTrue(msg.startsWith("Origin 不匹配：期望 https://127.0.0.1:8080，实际 https://bot.example.com"), msg)
        assertTrue(msg.contains("web-console.public-url"), msg)
    }

    @Test
    fun `缺少 Origin 头与超长值的提示`() {
        val policy = OriginPolicy("https://bot.example.com")
        assertTrue(policy.mismatchMessage(null, null).contains("缺少 Origin 头"))
        val long = "x".repeat(1000)
        assertTrue(policy.mismatchMessage(long, null).length < 300, "实际值应截断")
    }

    @Test
    fun `XFF 且未配置 public-url 时标记一次`() {
        val addr = ClientAddress(ip = "10.0.0.2", https = false, viaTrustedProxy = false, missingRealIpHeader = false)
        val unset = DeploymentStats(trustedProxiesConfigured = true, publicUrlConfigured = false)
        unset.observe(addr, hasForwardedFor = false)
        assertFalse(unset.snapshot().proxiedWithoutPublicUrl, "无 XFF 不标记")
        unset.observe(addr, hasForwardedFor = true)
        unset.observe(addr, hasForwardedFor = true)
        assertTrue(unset.snapshot().proxiedWithoutPublicUrl)

        val set = DeploymentStats(trustedProxiesConfigured = true, publicUrlConfigured = true)
        set.observe(addr, hasForwardedFor = true)
        assertFalse(set.snapshot().proxiedWithoutPublicUrl, "已配置 public-url 不标记")
    }
}