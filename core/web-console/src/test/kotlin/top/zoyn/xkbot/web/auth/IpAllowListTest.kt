package top.zoyn.xkbot.web.auth

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IpAllowListTest {

    @Test
    fun `空白名单放行所有`() {
        val list = IpAllowList.of(emptyList())
        assertTrue(list.allowAll)
        assertTrue(list.isAllowed("1.2.3.4"))
        assertTrue(list.isAllowed("8.8.8.8"))
    }

    @Test
    fun `精确 IPv4 匹配`() {
        val list = IpAllowList.of(listOf("203.0.113.5"))
        assertFalse(list.allowAll)
        assertTrue(list.isAllowed("203.0.113.5"))
        assertFalse(list.isAllowed("203.0.113.6"))
    }

    @Test
    fun `IPv4 CIDR 网段匹配`() {
        val list = IpAllowList.of(listOf("198.51.100.0/24"))
        assertTrue(list.isAllowed("198.51.100.1"))
        assertTrue(list.isAllowed("198.51.100.254"))
        assertFalse(list.isAllowed("198.51.101.1"), "/24 之外不匹配")
    }

    @Test
    fun `大网段 8 位前缀匹配`() {
        val list = IpAllowList.of(listOf("10.0.0.0/8"))
        assertTrue(list.isAllowed("10.1.2.3"))
        assertTrue(list.isAllowed("10.255.255.255"))
        assertFalse(list.isAllowed("11.0.0.1"))
    }

    @Test
    fun `多条规则任一匹配即放行`() {
        val list = IpAllowList.of(listOf("203.0.113.5", "10.0.0.0/8"))
        assertTrue(list.isAllowed("203.0.113.5"))
        assertTrue(list.isAllowed("10.9.9.9"))
        assertFalse(list.isAllowed("8.8.8.8"))
    }

    @Test
    fun `IPv6 精确与 CIDR 匹配`() {
        val list = IpAllowList.of(listOf("2001:db8::/32"))
        assertTrue(list.isAllowed("2001:db8::1"))
        assertTrue(list.isAllowed("2001:db8:abcd::1"))
        assertFalse(list.isAllowed("2001:db9::1"))
    }

    @Test
    fun `v4 规则不匹配 v6 地址 反之亦然`() {
        val list = IpAllowList.of(listOf("10.0.0.0/8"))
        assertFalse(list.isAllowed("2001:db8::1"))
    }

    @Test
    fun `非法规则被跳过 不影响其它规则`() {
        val list = IpAllowList.of(listOf("not-an-ip", "203.0.113.5", "999.999.999.999"))
        assertTrue(list.isAllowed("203.0.113.5"))
        assertFalse(list.isAllowed("1.1.1.1"))
    }

    @Test
    fun `带端口或方括号的来源也能匹配`() {
        // isAllowed 接收纯 IP；但 parseIp 内部能处理 [ipv6] 与 zone id
        val list = IpAllowList.of(listOf("2001:db8::/32"))
        assertTrue(list.isAllowed("[2001:db8::1]"))
        assertTrue(list.isAllowed("2001:db8::1%eth0"))
    }

    @Test
    fun `全是非法规则时退化为放行所有`() {
        // 所有规则解析失败 → rules 为空 → allowAll
        val list = IpAllowList.of(listOf("garbage", "also-bad"))
        assertTrue(list.allowAll)
        assertTrue(list.isAllowed("1.2.3.4"))
    }
}

class StripPortTest {

    @Test
    fun `IPv4 带端口剥成纯 IP`() {
        assertTrue(stripPort("1.2.3.4:54321") == "1.2.3.4")
    }

    @Test
    fun `IPv4 无端口原样返回`() {
        assertTrue(stripPort("1.2.3.4") == "1.2.3.4")
    }

    @Test
    fun `方括号 IPv6 带端口剥成纯 IPv6`() {
        assertTrue(stripPort("[2001:db8::1]:8090") == "2001:db8::1")
    }

    @Test
    fun `裸 IPv6 多冒号无端口原样返回`() {
        assertTrue(stripPort("2001:db8::1") == "2001:db8::1")
    }
}
