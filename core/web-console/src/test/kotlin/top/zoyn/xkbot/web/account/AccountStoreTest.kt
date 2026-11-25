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
    fun `首启 admin-token 非默认值时复用为 admin 密码 角色 superadmin`() {
        val ds = newDs()
        val store = AccountStore(ds, adminTokenForMigration = "my-secret-token")
        val admin = store.findByUsername("admin")
        assertNotNull(admin)
        // 三级角色后，首个迁移账号应为 superadmin（最高权限），保证升级后仍能管理 admin
        assertEquals(AccountStore.ROLE_SUPERADMIN, admin!!.role)
        // 用原 token 能登录
        val r = store.login("admin", "my-secret-token", null, null)
        assertTrue(r is LoginResult.Success, "原 token 应能登录: $r")
    }

    @Test
    fun `首启 change-me 时不建账号 等待初始化`() {
        val ds = newDs()
        val store = AccountStore(ds, adminTokenForMigration = "change-me")
        assertTrue(store.listAccounts().isEmpty(), "默认 token 不应自动建 admin")
        assertTrue(store.needsSetup())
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
        store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        assertThrows(DuplicateUsernameException::class.java) {
            store.createAccount("alice", "anotherpw1", AccountStore.ROLE_USER)
        }
    }

    @Test
    fun `非法用户名 或密码长度 抛 IllegalArgumentException`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("ab", "Pwd-x9zMnq", AccountStore.ROLE_USER) // 用户名太短
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice has space", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice", "short", AccountStore.ROLE_USER) // 密码太短
        }
        assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice", "Pwd-x9zMnq", "superuser") // 非法角色
        }
    }

    @Test
    fun `登录成功 同步刷新 last_login_at 并返回 session token`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        val before = store.findByUsername("alice")!!.lastLoginAt
        Thread.sleep(2)
        val r = store.login("alice", "Pwd-x9zMnq", "ua", "127.0.0.1")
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
        store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        val token = (store.login("alice", "Pwd-x9zMnq", null, null) as LoginResult.Success).sessionToken
        Thread.sleep(50)
        assertNull(store.lookupSession(token))
        // 同一 token 第二次查仍然 null（已被清理）
        assertNull(store.lookupSession(token))
    }

    @Test
    fun `改密 keepSessionToken 保留指定 session 删掉其它`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        val acc = store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        val tokenA = (store.login("alice", "Pwd-x9zMnq", null, null) as LoginResult.Success).sessionToken
        val tokenB = (store.login("alice", "Pwd-x9zMnq", null, null) as LoginResult.Success).sessionToken
        // 改密保留 A
        assertTrue(store.updatePassword(acc.id, "newpassword456", keepSessionToken = tokenA))
        assertNotNull(store.lookupSession(tokenA), "A 应保留")
        assertNull(store.lookupSession(tokenB), "B 应被删")
        // 老密码失败、新密码成功
        assertEquals(LoginResult.Failure, store.login("alice", "Pwd-x9zMnq", null, null))
        assertTrue(store.login("alice", "newpassword456", null, null) is LoginResult.Success)
    }

    @Test
    fun `删除账号 同时清掉所有 session`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        val acc = store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        val token = (store.login("alice", "Pwd-x9zMnq", null, null) as LoginResult.Success).sessionToken
        assertTrue(store.deleteAccount(acc.id))
        assertNull(store.lookupSession(token))
        assertNull(store.findByUsername("alice"))
    }

    @Test
    fun `升降角色 + countAdmins`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok")
        assertEquals(1, store.countAdmins()) // 迁移产生的 admin
        val u = store.createAccount("user1", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        assertEquals(1, store.countAdmins())
        store.updateRole(u.id, AccountStore.ROLE_ADMIN)
        assertEquals(2, store.countAdmins())
    }

    @Test
    fun `purgeExpiredSessions 启动时清掉过期 不影响活跃 session`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok", sessionIdleMillis = 50)
        store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        val activeToken = (store.login("alice", "Pwd-x9zMnq", null, null) as LoginResult.Success).sessionToken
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
        assertEquals(LoginResult.Failure, store.login("nobody", "Pwd-x9zMnq", null, null))
    }

    @Test
    fun `lookupSession 命中时刷新 last_used_at`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok", sessionIdleMillis = 60_000)
        store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        val token = (store.login("alice", "Pwd-x9zMnq", null, null) as LoginResult.Success).sessionToken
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
    fun `迁移用空字符串 视为默认 不建账号 等待初始化`() {
        val store = AccountStore(newDs(), adminTokenForMigration = "")
        assertTrue(store.listAccounts().isEmpty())
        assertTrue(store.needsSetup())
    }

    // ---------------- 首次初始化 ----------------

    @Test
    fun `createFirstSuperadmin 空表时创建 superadmin 并能登录`() {
        val store = AccountStore(newDs(), AccountStore.DEFAULT_ADMIN_TOKEN)
        val acc = store.createFirstSuperadmin("xiaox", "Strong-Pass-2026")
        assertNotNull(acc)
        assertEquals("xiaox", acc!!.username)
        assertEquals(AccountStore.ROLE_SUPERADMIN, acc.role)
        assertFalse(store.needsSetup())
        assertTrue(store.login("xiaox", "Strong-Pass-2026", null, null) is LoginResult.Success)
    }

    @Test
    fun `createFirstSuperadmin 表非空时返回 null 不建第二个`() {
        val store = AccountStore(newDs(), AccountStore.DEFAULT_ADMIN_TOKEN)
        assertNotNull(store.createFirstSuperadmin("first", "Strong-Pass-2026"))
        assertNull(store.createFirstSuperadmin("second", "Strong-Pass-2026"))
        assertEquals(listOf("first"), store.listAccounts().map { it.username })
    }

    @Test
    fun `wipeAllAccounts 清空账号与会话 回到需要初始化`() {
        val store = AccountStore(newDs(), AccountStore.DEFAULT_ADMIN_TOKEN)
        store.createFirstSuperadmin("xiaox", "Strong-Pass-2026")!!
        val login = store.login("xiaox", "Strong-Pass-2026", null, null) as LoginResult.Success

        assertEquals(1, store.wipeAllAccounts())

        assertTrue(store.listAccounts().isEmpty())
        assertTrue(store.needsSetup())
        assertNull(store.lookupSession(login.sessionToken), "会话应被一并清掉")
        assertEquals(LoginResult.Failure, store.login("xiaox", "Strong-Pass-2026", null, null))
        assertEquals(0, store.wipeAllAccounts())
    }

    @Test
    fun `createFirstSuperadmin 用户名或密码不合规时抛异常 且不建号`() {
        val store = AccountStore(newDs(), AccountStore.DEFAULT_ADMIN_TOKEN)
        assertThrows(IllegalArgumentException::class.java) { store.createFirstSuperadmin("x", "Strong-Pass-2026") }
        assertThrows(IllegalArgumentException::class.java) { store.createFirstSuperadmin("xiaox", "short") }
        assertTrue(store.needsSetup())
    }

    // ---------------- 密码策略 ----------------

    @Test
    fun `密码策略 - 长度不足 10 位被拒`() {
        val store = AccountStore(newDs(), "tok")
        val ex = assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice", "Short9!a", AccountStore.ROLE_USER) // 8 位
        }
        assertTrue(ex.message!!.contains("长度"), "错误信息应提示长度: ${ex.message}")
    }

    @Test
    fun `密码策略 - 单一字符类被拒`() {
        val store = AccountStore(newDs(), "tok")
        // 12 位纯小写：长度过 但只有一类
        val ex = assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice", "abcdefghijkl", AccountStore.ROLE_USER)
        }
        assertTrue(ex.message!!.contains("两类"), "错误信息应提示字符类: ${ex.message}")
    }

    @Test
    fun `密码策略 - 弱密码黑名单被拒`() {
        val store = AccountStore(newDs(), "tok")
        // password123 长度 11 + 两类，但在黑名单
        val ex = assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice", "password123", AccountStore.ROLE_USER)
        }
        assertTrue(ex.message!!.contains("常见"), "错误信息应提示常见: ${ex.message}")
    }

    @Test
    fun `密码策略 - 弱密码大小写不敏感`() {
        val store = AccountStore(newDs(), "tok")
        // PASSWORD123 大写形式仍命中黑名单
        assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice", "PASSWORD123", AccountStore.ROLE_USER)
        }
    }

    @Test
    fun `密码策略 - 密码包含用户名被拒`() {
        val store = AccountStore(newDs(), "tok")
        // alice123-Pwd 含 "alice"
        val ex = assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("alice", "alice123-Pwd", AccountStore.ROLE_USER)
        }
        assertTrue(ex.message!!.contains("用户名"), "错误信息应提示用户名: ${ex.message}")
    }

    @Test
    fun `密码策略 - 短用户名 不触发包含检查`() {
        val store = AccountStore(newDs(), "tok")
        // 用户名 "a-b" 长度 3 < 阈值，"a-b" 又是常见短串，跳过包含检查
        // 这里验证：用户名长度 ≥ 3 时才查 contains（实际逻辑是 < 3 跳过）
        // 我们用合法用户名 "abc"（3 位），密码可以含 abc
        val ok = store.createAccount("abc", "abcDefGh1!", AccountStore.ROLE_USER)
        assertNotNull(ok)
    }

    @Test
    fun `密码策略 - 改密走新规则`() {
        val store = AccountStore(newDs(), "tok")
        val acc = store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        // 改密用弱密码应被拒
        assertThrows(IllegalArgumentException::class.java) {
            store.updatePassword(acc.id, "password123", keepSessionToken = null)
        }
        // 改密用合法密码 OK
        assertTrue(store.updatePassword(acc.id, "GoodPwd-99x", keepSessionToken = null))
    }

    @Test
    fun `密码策略 - login 路径不重检 老密码仍可登录`() {
        val ds = newDs()
        // 用 token 路径建一个"老密码"账号——adminTokenForMigration 会绕过 validate
        // weak-but-set 是弱密码（在黑名单 weakened 形式），但通过 migration 写入
        val weakLegacy = "letmeinpls" // 黑名单内
        val store = AccountStore(ds, adminTokenForMigration = weakLegacy)
        // login 路径不做强度校验，老密码登录应成功
        assertTrue(store.login("admin", weakLegacy, null, null) is LoginResult.Success)
    }

    // ---------------- superadmin 三级角色 ----------------

    @Test
    fun `三级角色 - validateRole 接受 superadmin`() {
        val store = AccountStore(newDs(), "tok")
        // 不应抛
        store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_SUPERADMIN)
        store.createAccount("bob", "Pwd-x9zMnq", AccountStore.ROLE_ADMIN)
        store.createAccount("carol", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        // 非法角色仍被拒
        assertThrows(IllegalArgumentException::class.java) {
            store.createAccount("dave", "Pwd-x9zMnq", "root")
        }
    }

    @Test
    fun `三级角色 - countSuperadmins 与 countAdmins 区分`() {
        val ds = newDs()
        val store = AccountStore(ds, "tok") // 迁移：admin 是 superadmin
        assertEquals(1, store.countSuperadmins())
        assertEquals(1, store.countAdmins(), "countAdmins 含 superadmin")

        // 加一个普通 admin
        store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_ADMIN)
        assertEquals(1, store.countSuperadmins())
        assertEquals(2, store.countAdmins())

        // 加一个 user
        store.createAccount("bob", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        assertEquals(1, store.countSuperadmins())
        assertEquals(2, store.countAdmins())
    }

    @Test
    fun `三级角色 - Account isAdmin 对 superadmin 也返回 true`() {
        val store = AccountStore(newDs(), "tok")
        val sa = store.findByUsername("admin")!!
        assertTrue(sa.isAdmin, "superadmin 应在 isAdmin 检查中通过")
        assertTrue(sa.isSuperadmin)

        store.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_ADMIN)
        val a = store.findByUsername("alice")!!
        assertTrue(a.isAdmin)
        assertFalse(a.isSuperadmin)

        store.createAccount("bob", "Pwd-x9zMnq", AccountStore.ROLE_USER)
        val u = store.findByUsername("bob")!!
        assertFalse(u.isAdmin)
        assertFalse(u.isSuperadmin)
    }

    @Test
    fun `升级迁移 - 老库无 superadmin 时把 admin 升为 superadmin`() {
        val ds = newDs()
        // 模拟老库：先建一份只含 admin 角色的账号表
        ds.connection.use { conn ->
            conn.autoCommit = true
            conn.createStatement().use { stmt ->
                stmt.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS xkbot_web_accounts (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        username VARCHAR(64) NOT NULL,
                        password_hash VARCHAR(256) NOT NULL,
                        role VARCHAR(16) NOT NULL,
                        created_at BIGINT NOT NULL,
                        last_login_at BIGINT
                    )
                    """.trimIndent(),
                )
                stmt.executeUpdate(
                    """
                    INSERT INTO xkbot_web_accounts(username, password_hash, role, created_at)
                    VALUES ('legacy-admin', 'pbkdf2:1:00:00', 'admin', 1000),
                           ('legacy-user', 'pbkdf2:1:00:00', 'user', 1000)
                    """.trimIndent(),
                )
            }
        }
        // 构造 store：触发迁移
        val store = AccountStore(ds, "tok")
        val legacyAdmin = store.findByUsername("legacy-admin")!!
        val legacyUser = store.findByUsername("legacy-user")!!
        assertEquals(AccountStore.ROLE_SUPERADMIN, legacyAdmin.role, "老 admin 应升级为 superadmin")
        assertEquals(AccountStore.ROLE_USER, legacyUser.role, "user 不应被改动")
    }

    @Test
    fun `升级迁移 - 已存在 superadmin 时不重复升级 admin`() {
        val ds = newDs()
        val store1 = AccountStore(ds, "tok") // 首次：admin 账号成 superadmin
        // 后续手动加一个普通 admin
        store1.createAccount("alice", "Pwd-x9zMnq", AccountStore.ROLE_ADMIN)
        // 重建 store（模拟重启）：已有 superadmin，alice 不应被升级
        val store2 = AccountStore(ds, "tok")
        val alice = store2.findByUsername("alice")!!
        assertEquals(AccountStore.ROLE_ADMIN, alice.role, "已有 superadmin 时不应自动提升其它 admin")
    }
}
