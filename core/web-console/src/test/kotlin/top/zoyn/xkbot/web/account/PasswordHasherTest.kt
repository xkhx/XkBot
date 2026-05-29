package top.zoyn.xkbot.web.account

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PasswordHasherTest {

    @Test
    fun `same password produces different hashes due to random salt`() {
        val a = PasswordHasher.hash("hunter2")
        val b = PasswordHasher.hash("hunter2")
        assertNotEquals(a, b, "salt 应让两次哈希结果不同")
    }

    @Test
    fun `verify accepts correct password`() {
        val h = PasswordHasher.hash("correct horse battery staple")
        assertTrue(PasswordHasher.verify("correct horse battery staple", h))
    }

    @Test
    fun `verify rejects wrong password`() {
        val h = PasswordHasher.hash("correct horse battery staple")
        assertFalse(PasswordHasher.verify("wrong password", h))
        assertFalse(PasswordHasher.verify("", h))
    }

    @Test
    fun `verify on malformed encoding returns false not throws`() {
        assertFalse(PasswordHasher.verify("any", "not-pbkdf2-format"))
        assertFalse(PasswordHasher.verify("any", "pbkdf2:abc:salt:hash"))
        assertFalse(PasswordHasher.verify("any", "pbkdf2:1000:not_base64!:also_not!"))
        assertFalse(PasswordHasher.verify("any", ""))
    }

    @Test
    fun `iterations from header is honored when verifying`() {
        // 用低迭代数生成的 hash，仍能被默认设置 verify 通过——因为 verify 读 header
        val h = PasswordHasher.hash("pw", iterations = 10_000)
        assertTrue(h.startsWith("pbkdf2:10000:"))
        assertTrue(PasswordHasher.verify("pw", h))
    }

    @Test
    fun `hash rejects iterations below floor`() {
        assertThrows(IllegalArgumentException::class.java) {
            PasswordHasher.hash("pw", iterations = 100)
        }
    }
}
