package top.zoyn.xkbot.web.auth

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.MessageDigest
import java.util.HexFormat

class EntryGateTest {

    private fun tokenOf(code: String): String =
        HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest("xkbot-entry:$code".toByteArray(Charsets.UTF_8)),
        )

    @Test
    fun `空值与空白视为未启用`() {
        for (raw in listOf("", "   ")) {
            val gate = EntryGate(raw)
            assertFalse(gate.enabled, "raw=[$raw]")
            assertFalse(gate.invalid, "raw=[$raw]")
            assertNull(gate.code)
        }
    }

    @Test
    fun `非法安全码标记为 invalid 且不启用`() {
        for (raw in listOf("abc", "有点长", "with/slash", "has space", "a".repeat(65))) {
            val gate = EntryGate(raw)
            assertTrue(gate.invalid, "raw=[$raw]")
            assertFalse(gate.enabled, "raw=[$raw]")
        }
    }

    @Test
    fun `合法安全码启用且首尾空白被忽略`() {
        val gate = EntryGate("  My-Secret_01  ")
        assertTrue(gate.enabled)
        assertFalse(gate.invalid)
        assertEquals("My-Secret_01", gate.code)
    }

    @Test
    fun `路径匹配只认完整的解锁地址`() {
        val gate = EntryGate("My-Secret_01")
        assertTrue(gate.matchesPath("/My-Secret_01"))
        assertTrue(gate.matchesPath("/My-Secret_01/"))
        assertFalse(gate.matchesPath("/My-Secret_01/x"))
        assertFalse(gate.matchesPath("/My-Secret_0"))
        assertFalse(gate.matchesPath("/"))
        assertFalse(gate.matchesPath("/my-secret_01"), "大小写敏感")
        assertFalse(EntryGate("").matchesPath("/anything"))
    }

    @Test
    fun `Cookie 值必须是安全码的 SHA-256`() {
        val gate = EntryGate("My-Secret_01")
        assertTrue(gate.matchesCookie(tokenOf("My-Secret_01")))
        assertFalse(gate.matchesCookie("My-Secret_01"), "不允许明文安全码当 Cookie")
        assertFalse(gate.matchesCookie(tokenOf("other")))
        assertFalse(gate.matchesCookie(null))
        assertFalse(gate.matchesCookie(""))
    }

    @Test
    fun `未启用时任何 Cookie 都不通过`() {
        val gate = EntryGate("")
        assertFalse(gate.matchesCookie(tokenOf("anything")))
    }

    @Test
    fun `Cookie 名按 HTTPS 区分`() {
        val gate = EntryGate("My-Secret_01")
        assertEquals("__Host-xk_entry", gate.nameFor(https = true))
        assertEquals("xk_entry", gate.nameFor(https = false))
    }
}
