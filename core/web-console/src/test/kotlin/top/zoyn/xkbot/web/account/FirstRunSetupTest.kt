package top.zoyn.xkbot.web.account

import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.security.SecureRandom
import java.util.UUID

class FirstRunSetupTest {

    private val password = "Strong-Pass-2026"

    private fun store(adminToken: String = AccountStore.DEFAULT_ADMIN_TOKEN): AccountStore {
        val ds = JdbcDataSource().apply {
            setUrl("jdbc:h2:mem:setup-${UUID.randomUUID()};DB_CLOSE_DELAY=-1")
            user = "sa"
        }
        return AccountStore(ds, adminToken)
    }

    @Test
    fun `安装码为 4 组 4 位 不含易混字符`() {
        val rng = SecureRandom()
        repeat(200) {
            val code = FirstRunSetup.generateCode(rng)
            assertTrue(Regex("[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}").matches(code), code)
        }
    }

    @Test
    fun `空表时需要初始化 并给出安装码`() {
        val setup = FirstRunSetup(store())
        assertTrue(setup.required)
        assertNotNull(setup.pendingCode)
    }

    @Test
    fun `安装码错误返回 BadCode 不建号`() {
        val s = store()
        val setup = FirstRunSetup(s)
        assertEquals(FirstRunSetup.Result.BadCode, setup.complete("AAAA-AAAA-AAAA-AAAA", "xiaox", password))
        assertEquals(FirstRunSetup.Result.BadCode, setup.complete("", "xiaox", password))
        assertTrue(s.needsSetup())
        assertTrue(setup.required)
    }

    @Test
    fun `安装码忽略大小写 横线与空白 成功后作废`() {
        val s = store()
        val setup = FirstRunSetup(s)
        val code = setup.pendingCode!!
        val sloppy = " " + code.lowercase().replace("-", " ") + " "
        val r = setup.complete(sloppy, "xiaox", password)
        assertTrue(r is FirstRunSetup.Result.Success, "$r")
        assertEquals(AccountStore.ROLE_SUPERADMIN, (r as FirstRunSetup.Result.Success).account.role)
        assertFalse(setup.required)
        assertNull(setup.pendingCode)
        // 同一个码不能再建第二个管理员
        assertEquals(FirstRunSetup.Result.NotRequired, setup.complete(code, "other", password))
        assertEquals(listOf("xiaox"), s.listAccounts().map { it.username })
    }

    @Test
    fun `用户名或密码不合规返回 Invalid 安装码保留可重试`() {
        val setup = FirstRunSetup(store())
        val code = setup.pendingCode!!
        val bad = setup.complete(code, "xiaox", "short")
        assertTrue(bad is FirstRunSetup.Result.Invalid, "$bad")
        assertTrue((bad as FirstRunSetup.Result.Invalid).message.contains("10"), bad.message)
        assertTrue(setup.required)
        assertTrue(setup.complete(code, "xiaox", password) is FirstRunSetup.Result.Success)
    }

    @Test
    fun `reset 重新生成安装码 旧码失效`() {
        val s = store()
        val setup = FirstRunSetup(s)
        val old = setup.pendingCode!!
        assertTrue(setup.complete(old, "xiaox", password) is FirstRunSetup.Result.Success)
        assertFalse(setup.required)

        s.wipeAllAccounts()
        val fresh = setup.reset()

        assertTrue(setup.required)
        assertEquals(fresh, setup.pendingCode)
        assertEquals(FirstRunSetup.Result.BadCode, setup.complete(old, "other", password), "旧安装码应作废")
        assertTrue(setup.complete(fresh, "root", password) is FirstRunSetup.Result.Success)
    }

    @Test
    fun `已有账号时不需要初始化`() {
        // admin-token 非默认值：AccountStore 已自动建 admin
        val setup = FirstRunSetup(store(adminToken = "my-secret-token"))
        assertFalse(setup.required)
        assertNull(setup.pendingCode)
        assertEquals(FirstRunSetup.Result.NotRequired, setup.complete("ANY", "xiaox", password))
    }
}
