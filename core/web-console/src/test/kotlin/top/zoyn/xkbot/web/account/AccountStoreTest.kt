package top.zoyn.xkbot.web.account

import org.h2.jdbcx.JdbcDataSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import javax.sql.DataSource

/**
 * AccountStore 行为校验。每个测试用独立 H2 in-memory（DB_CLOSE_DELAY=-1 让连接关闭后
 * 库不消失，但用 random db name 隔离用例）。
 */
class AccountStoreTest {

    private fun newDs(): DataSource {
        val name = "test-${UUID.randomUUID()}"
        val ds = JdbcDataSource()
        ds.setUrl("jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1")
        ds.user = "sa"
        return ds
    }

    @Test
    fun `首启 admin-token 非默认值时复用为 admin 密码`() {
        val ds = newDs()
        val store = AccountStore(ds, adminTokenForMigration = "my-secret-token")
        val admin = store.findByUsername("admin")
        assertNotNull(admin)
        assertEquals(AccountStore.ROLE_ADMIN, admin!!.role)
        // 用原 token 能登录
        val r = store.login("admin", "my-secret-token", null, null)
        assertTrue(r is LoginResult.Success, "原 token 应能登录: $r")
    }

    @Test
    fun `首启 change-me 时生成随机密码 不是 change-me`() {
        val ds = newDs()
        val store = AccountStore(ds, adminTokenForMigration = "change-me")
        // change-me 本身登录失败
        assertEquals(LoginResult.Failure, store.login("admin", "change-me", null, null))
    }

    @Test
    fun `表非空时跳过迁移 即使 token 变化`() {
        val ds = newDs()
        AccountStore(ds, adminTokenForMigration = "first-token")
        // 第二次启动用别的 token，但表已有 admin，不应再创建
        val store2 = AccountStore(ds, adminTokenForMigration = "second-token")
        assertEquals(1, store2.listAccounts().size)
        // 老 token 仍能登录
        assertTrue(store2.login("admin", "first-token", null, null) is LoginResult.Success)
        assertEquals(LoginResult.Failure, store2.login("admin", "second-token", null, null))
    }

    @Test
    fun `创建普通账号 用户名重复抛 DuplicateUsernameException`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        store.createAccount("alice", "password123", AccountStore.ROLE_USER)
        assertThrows(DuplicateUsernameException::class.java) {
            store.createAccount("alice", "anotherpw1", AccountStore.ROLE_USER)
        }
    }

    @Test
    fun `非法用户名 或密码长度 抛 IllegalArgumentException`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("ab", "password123", AccountStore.ROLE_USER) // 用户名太短
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice has space", "password123", AccountStore.ROLE_USER)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice", "short", AccountStore.ROLE_USER) // 密码太短
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice", "password123", "superuser") // 非法角色
        }
    }

    @Test
    fun `登录成功 同步刷新 last_login_at 并返回 session token`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        store.createAccount("alice", "password123", AccountStore.ROLE_USER)
        val before = store.findByUsername("alice")!!.lastLoginAt
        Thread.sleep(2)
        val r = store.login("alice", "password123", "ua", "127.0.0.1")
        assertTrue(r is LoginResult.Success)
        val success = r as LoginResult.Success
        assertEquals("alice", success.account.username)
        assertNotEquals(before, success.account.lastLoginAt)
        // 用返回的 session token 能查到当前账号
        val current = store.lookupSession(success.sessionToken)
        assertNotNull(current)
        assertEquals(success.account.id, current!!.id)
    }

    @Test
    fun `lookupSession 长度过短直接返回 null 不查库`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        assertNull(store.lookupSession("short"))
        assertNull(store.lookupSession(""))
    }

    @Test
    fun `session 过期后查询返回 null 并删掉记录`() {
        val ds = newDs()
        // 1 ms idle，立即过期
        val store = AccountStore(ds, "tok", sessionIdleMillis = 1)
        store.createAccount("alice", "password123", AccountStore.ROLE_USER)
        val token = (store.login("alice", "password123", null, null) as LoginResult.Success).sessionToken
        Thread.sleep(50)
        assertNull(store.lookupSession(token))
        // 同一 token 第二次查仍然 null（已被清理）
        assertNull(store.lookupSession(token))
    }

    @Test
    fun `改密 keepSessionToken 保留指定 session 删掉其它`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        val acc = store.createAccount("alice", "password123", AccountStore.ROLE_USER)
        val tokenA = (store.login("alice", "password123", null, null) as LoginResult.Success).sessionToken
        val tokenB = (store.login("alice", "password123", null, null) as LoginResult.Success).sessionToken
        // 改密保留 A
        assertTrue(store.updatePassword(acc.id, "newpassword456", keepSessionToken = tokenA))
        assertNotNull(store.lookupSession(tokenA), "A 应保留")
        assertNull(store.lookupSession(tokenB), "B 应被删")
        // 老密码失败、新密码成功
        assertEquals(LoginResult.Failure, store.login("alice", "password123", null, null))
        assertTrue(store.login("alice", "newpassword456", null, null) is LoginResult.Success)
    }

    @Test
    fun `删除账号 同时清掉所有 session`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        val acc = store.createAccount("alice", "password123", AccountStore.ROLE_USER)
        val token = (store.login("alice", "password123", null, null) as LoginResult.Success).sessionToken
        assertTrue(store.deleteAccount(acc.id))
        assertNull(store.lookupSession(token))
        assertNull(store.findByUsername("alice"))
    }

    @Test
    fun `升降角色 + countAdmins`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        assertEquals(1, store.countAdmins()) // 迁移产生的 admin
        val u = store.createAccount("user1", "password123", AccountStore.ROLE_USER)
        assertEquals(1, store.countAdmins())
        store.updateRole(u.id, AccountStore.ROLE_ADMIN)
        assertEquals(2, store.countAdmins())
    }

    @Test
    fun `purgeExpiredSessions 启动时清掉过期 不影响活跃 session`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok", sessionIdleMillis = 50)
        store.createAccount("alice", "password123", AccountStore.ROLE_USER)
        val activeToken = (store.login("alice", "password123", null, null) as LoginResult.Success).sessionToken
        Thread.sleep(80)
        // 此时 activeToken 已过期，但 lookupSession 才会清；purgeExpiredSessions 主动清
        val n = store.purgeExpiredSessions()
        assertTrue(n >= 1, "应清掉至少一条过期 session, got $n")
        assertNull(store.lookupSession(activeToken))
    }

    @Test
    fun `用户不存在的登录失败 不抛异常 等同密码错误`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        assertEquals(LoginResult.Failure, store.login("nobody", "password123", null, null))
    }

    @Test
    fun `lookupSession 命中时刷新 last_used_at`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok", sessionIdleMillis = 60_000)
        store.createAccount("alice", "password123", AccountStore.ROLE_USER)
        val token = (store.login("alice", "password123", null, null) as LoginResult.Success).sessionToken
        // 先查一次
        assertNotNull(store.lookupSession(token))
        Thread.sleep(20)
        // 再查应继续有效
        assertNotNull(store.lookupSession(token))
        // 删除后查不到
        assertTrue(store.deleteSession(token))
        assertNull(store.lookupSession(token))
    }

    @Test
    fun `非法 token 校验失败 不污染数据库`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        assertNull(store.lookupSession("a".repeat(33))) // 长度 33 但内容随便（hex 不匹配也无所谓）
        // 边界：长度过长
        assertNull(store.lookupSession("a".repeat(200)))
    }

    @Test
    fun `迁移用空字符串 视为默认 走随机密码路径`() {
        val ds = newDs()
        val store = AccountStore(ds, adminTokenForMigration = "")
        // 不能用空字符串登录
        assertEquals(LoginResult.Failure, store.login("admin", "", null, null))
    }
}
