package top.zoyn.xkbot.web.account

import org.slf4j.LoggerFactory
import java.security.SecureRandom
import java.sql.ResultSet
import java.sql.SQLException
import java.sql.Statement
import java.util.HexFormat
import javax.sql.DataSource

/**
 * 账号 / 会话存储。
 *
 * 数据模型只有两张表，CRUD 简单，直接走原生 JDBC + DataSource，避免 web-console
 * 模块拽进 Exposed/storage-impl 依赖。底层数据源由 [top.zoyn.xkbot.api.storage.StorageService]
 * 提供（默认 H2 file），DDL 用跨 dialect 的最小子集（INTEGER PK / VARCHAR / BIGINT）。
 *
 * 启动顺序：
 * 1. 构造时 [ensureSchema] 建表（IF NOT EXISTS 兼容 H2 / SQLite / MySQL / PostgreSQL）
 * 2. [migrateOnFirstRun] 在 accounts 空表时按 [adminTokenForMigration] 创建首个 admin 账号
 * 3. [purgeExpiredSessions] 启动时清一次老 session（30 天 idle）
 *
 * 线程安全：所有方法都在每次调用时从 DataSource 申请新连接、立即归还；不持有连接状态。
 */
public class AccountStore(
    private val dataSource: DataSource,
    /**
     * 仅供首启迁移使用：accounts 空表 + 此值非默认 `change-me` 时，会以本值作密码
     * 创建 admin 账号；为 `change-me` / 空时，生成随机初始密码并显眼日志打印。
     */
    private val adminTokenForMigration: String,
    private val sessionIdleMillis: Long = DEFAULT_SESSION_IDLE_MILLIS,
) {

    public companion object {
        public const val DEFAULT_SESSION_IDLE_MILLIS: Long = 30L * 24 * 60 * 60 * 1000

        /** 用户名校验：3–30 字符，仅 `[a-zA-Z0-9_-]`。 */
        public val USERNAME_REGEX: Regex = Regex("[a-zA-Z0-9_-]{3,30}")
        public const val MIN_PASSWORD_LEN: Int = 8

        public const val ROLE_ADMIN: String = "admin"
        public const val ROLE_USER: String = "user"

        /** 占位 hash，用于"用户不存在"时跑一次 verify 抹平计时差。 */
        private val DUMMY_HASH: String = PasswordHasher.hash("xkbot-timing-attack-dummy-credential")
    }

    private val logger = LoggerFactory.getLogger(AccountStore::class.java)
    private val rng = SecureRandom()

    init {
        ensureSchema()
        migrateOnFirstRun()
        purgeExpiredSessions()
    }

    // -- DDL --

    private fun ensureSchema() {
        dataSource.connection.use { conn ->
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
                // H2 / MySQL / PostgreSQL 都支持 UNIQUE INDEX；分开建避免 CREATE TABLE
                // 内 INDEX 子句的方言差异
                stmt.executeUpdate(
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_xkbot_web_accounts_username " +
                        "ON xkbot_web_accounts(username)",
                )
                stmt.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS xkbot_web_sessions (
                        token VARCHAR(128) NOT NULL PRIMARY KEY,
                        account_id BIGINT NOT NULL,
                        created_at BIGINT NOT NULL,
                        last_used_at BIGINT NOT NULL,
                        user_agent VARCHAR(256),
                        remote_addr VARCHAR(64)
                    )
                    """.trimIndent(),
                )
                stmt.executeUpdate(
                    "CREATE INDEX IF NOT EXISTS idx_xkbot_web_sessions_account " +
                        "ON xkbot_web_sessions(account_id)",
                )
            }
        }
    }

    /**
     * accounts 空表时创建首个 admin 账号。
     * - [adminTokenForMigration] 非默认值 → 复用为密码（让老用户拿原 token 登录）
     * - 否则随机生成 32-hex 初始密码并显眼日志打印
     *
     * 多次启动幂等：表非空直接跳过。
     */
    private fun migrateOnFirstRun() {
        if (countAccounts() > 0) return

        val (password, isReused) = if (
            adminTokenForMigration.isNotBlank() &&
            adminTokenForMigration != "change-me"
        ) {
            adminTokenForMigration to true
        } else {
            randomPasswordHex() to false
        }
        val now = System.currentTimeMillis()
        val hash = PasswordHasher.hash(password)
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                """
                INSERT INTO xkbot_web_accounts(username, password_hash, role, created_at)
                VALUES (?, ?, ?, ?)
                """.trimIndent(),
            ).use { ps ->
                ps.setString(1, "admin")
                ps.setString(2, hash)
                ps.setString(3, ROLE_ADMIN)
                ps.setLong(4, now)
                ps.executeUpdate()
            }
        }
        if (isReused) {
            logger.info(
                "首次启动：已复用现有 admin-token 创建首个 admin 账号。" +
                    "请用 admin / <你的 admin-token> 登录后立即修改密码。",
            )
        } else {
            // 显眼提示初始密码：日志高 visibility，避免被普通信息淹没
            val banner = """

                ╔════════════════════════════════════════════════════════════════════╗
                ║  XkBot 首次启动 - 已创建初始管理员账号                                ║
                ║                                                                    ║
                ║  用户名 : admin                                                    ║
                ║  初始密码: $password    ║
                ║                                                                    ║
                ║  请立即登录后修改密码。本提示仅显示一次。                              ║
                ╚════════════════════════════════════════════════════════════════════╝

            """.trimIndent()
            logger.warn(banner)
        }
    }

    private fun randomPasswordHex(): String {
        val bytes = ByteArray(16).also(rng::nextBytes)
        return HexFormat.of().formatHex(bytes)
    }

    // -- accounts CRUD --

    public fun listAccounts(): List<Account> {
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                """
                SELECT id, username, role, created_at, last_login_at
                FROM xkbot_web_accounts ORDER BY id ASC
                """.trimIndent(),
            ).use { ps ->
                ps.executeQuery().use { rs ->
                    val list = mutableListOf<Account>()
                    while (rs.next()) list += rowToAccount(rs)
                    return list
                }
            }
        }
    }

    public fun getById(id: Long): Account? {
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                """
                SELECT id, username, role, created_at, last_login_at
                FROM xkbot_web_accounts WHERE id = ?
                """.trimIndent(),
            ).use { ps ->
                ps.setLong(1, id)
                ps.executeQuery().use { rs -> return if (rs.next()) rowToAccount(rs) else null }
            }
        }
    }

    public fun findByUsername(username: String): Account? {
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                """
                SELECT id, username, role, created_at, last_login_at
                FROM xkbot_web_accounts WHERE username = ?
                """.trimIndent(),
            ).use { ps ->
                ps.setString(1, username)
                ps.executeQuery().use { rs -> return if (rs.next()) rowToAccount(rs) else null }
            }
        }
    }

    /**
     * 创建账号；用户名 / 密码不合法时抛 [IllegalArgumentException]，重名抛
     * [DuplicateUsernameException]。返回新建账号的快照（不含 password_hash）。
     */
    public fun createAccount(username: String, password: String, role: String): Account {
        validateUsername(username)
        validatePassword(password)
        validateRole(role)
        val now = System.currentTimeMillis()
        val hash = PasswordHasher.hash(password)
        try {
            dataSource.connection.use { conn ->
                conn.prepareStatement(
                    """
                    INSERT INTO xkbot_web_accounts(username, password_hash, role, created_at)
                    VALUES (?, ?, ?, ?)
                    """.trimIndent(),
                    Statement.RETURN_GENERATED_KEYS,
                ).use { ps ->
                    ps.setString(1, username)
                    ps.setString(2, hash)
                    ps.setString(3, role)
                    ps.setLong(4, now)
                    ps.executeUpdate()
                    ps.generatedKeys.use { keys ->
                        if (!keys.next()) error("INSERT 没返回 generated key")
                        val id = keys.getLong(1)
                        return Account(id, username, role, now, null)
                    }
                }
            }
        } catch (e: SQLException) {
            // H2 unique 冲突 SQLState=23505；MySQL=23000；都用 23 前缀
            if (e.sqlState?.startsWith("23") == true) {
                throw DuplicateUsernameException(username)
            }
            throw e
        }
    }

    /** 删除账号；同时级联删 sessions（手动级联，避免依赖 FK 约束跨方言）。 */
    public fun deleteAccount(id: Long): Boolean {
        dataSource.connection.use { conn ->
            conn.autoCommit = false
            try {
                conn.prepareStatement("DELETE FROM xkbot_web_sessions WHERE account_id = ?").use { ps ->
                    ps.setLong(1, id)
                    ps.executeUpdate()
                }
                val affected = conn.prepareStatement("DELETE FROM xkbot_web_accounts WHERE id = ?").use { ps ->
                    ps.setLong(1, id)
                    ps.executeUpdate()
                }
                conn.commit()
                return affected > 0
            } catch (t: Throwable) {
                runCatching { conn.rollback() }
                throw t
            } finally {
                conn.autoCommit = true
            }
        }
    }

    /**
     * 升降角色。返回 true 表示更新成功。
     * 调用方应当先调 [countAdmins] 拒绝把最后一个 admin 降级（store 不知 admin 数量约束）。
     */
    public fun updateRole(id: Long, role: String): Boolean {
        validateRole(role)
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                "UPDATE xkbot_web_accounts SET role = ? WHERE id = ?",
            ).use { ps ->
                ps.setString(1, role)
                ps.setLong(2, id)
                return ps.executeUpdate() > 0
            }
        }
    }

    /**
     * 改密码 + 可选 session 清理。
     * @param keepSessionToken 保留指定 session（管理员给自己改密码时传当前 session
     *   token 让本设备保活，其它设备失效）；为 null 时清空全部 session
     */
    public fun updatePassword(id: Long, newPassword: String, keepSessionToken: String?): Boolean {
        validatePassword(newPassword)
        val hash = PasswordHasher.hash(newPassword)
        dataSource.connection.use { conn ->
            conn.autoCommit = false
            try {
                val updated = conn.prepareStatement(
                    "UPDATE xkbot_web_accounts SET password_hash = ? WHERE id = ?",
                ).use { ps ->
                    ps.setString(1, hash)
                    ps.setLong(2, id)
                    ps.executeUpdate()
                }
                if (updated == 0) {
                    conn.rollback()
                    return false
                }
                if (keepSessionToken != null) {
                    conn.prepareStatement(
                        "DELETE FROM xkbot_web_sessions WHERE account_id = ? AND token <> ?",
                    ).use { ps ->
                        ps.setLong(1, id)
                        ps.setString(2, keepSessionToken)
                        ps.executeUpdate()
                    }
                } else {
                    conn.prepareStatement(
                        "DELETE FROM xkbot_web_sessions WHERE account_id = ?",
                    ).use { ps ->
                        ps.setLong(1, id)
                        ps.executeUpdate()
                    }
                }
                conn.commit()
                return true
            } catch (t: Throwable) {
                runCatching { conn.rollback() }
                throw t
            } finally {
                conn.autoCommit = true
            }
        }
    }

    public fun countAdmins(): Int {
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                "SELECT COUNT(*) FROM xkbot_web_accounts WHERE role = ?",
            ).use { ps ->
                ps.setString(1, ROLE_ADMIN)
                ps.executeQuery().use { rs -> rs.next(); return rs.getInt(1) }
            }
        }
    }

    private fun countAccounts(): Int {
        dataSource.connection.use { conn ->
            conn.createStatement().use { stmt ->
                stmt.executeQuery("SELECT COUNT(*) FROM xkbot_web_accounts").use { rs ->
                    rs.next(); return rs.getInt(1)
                }
            }
        }
    }

    // -- login / sessions --

    /**
     * 登录：用户名 + 密码 → session token（成功）/ null（失败）。成功时同步更新
     * `last_login_at`。
     *
     * 即使用户名不存在也跑一次 [PasswordHasher.verify]（用占位 hash），避免计时攻击
     * 暴露"该用户名是否存在"。
     */
    public fun login(
        username: String,
        password: String,
        userAgent: String?,
        remoteAddr: String?,
    ): LoginResult {
        val account = findByUsername(username)
        // 计时攻击防御：账号不存在也跑一次 hash verify
        val ok = if (account == null) {
            PasswordHasher.verify(password, DUMMY_HASH)
            false
        } else {
            val storedHash = readPasswordHash(account.id) ?: return LoginResult.Failure
            PasswordHasher.verify(password, storedHash)
        }
        if (!ok || account == null) return LoginResult.Failure

        val token = newToken()
        val now = System.currentTimeMillis()
        dataSource.connection.use { conn ->
            conn.autoCommit = false
            try {
                conn.prepareStatement(
                    """
                    INSERT INTO xkbot_web_sessions(token, account_id, created_at, last_used_at, user_agent, remote_addr)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                ).use { ps ->
                    ps.setString(1, token)
                    ps.setLong(2, account.id)
                    ps.setLong(3, now)
                    ps.setLong(4, now)
                    ps.setString(5, userAgent?.take(255))
                    ps.setString(6, remoteAddr?.take(63))
                    ps.executeUpdate()
                }
                conn.prepareStatement(
                    "UPDATE xkbot_web_accounts SET last_login_at = ? WHERE id = ?",
                ).use { ps ->
                    ps.setLong(1, now)
                    ps.setLong(2, account.id)
                    ps.executeUpdate()
                }
                conn.commit()
            } catch (t: Throwable) {
                runCatching { conn.rollback() }
                throw t
            } finally {
                conn.autoCommit = true
            }
        }
        return LoginResult.Success(account.copy(lastLoginAt = now), token)
    }

    private fun readPasswordHash(id: Long): String? {
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                "SELECT password_hash FROM xkbot_web_accounts WHERE id = ?",
            ).use { ps ->
                ps.setLong(1, id)
                ps.executeQuery().use { rs -> return if (rs.next()) rs.getString(1) else null }
            }
        }
    }

    /**
     * 仅校验账号密码是否匹配，不创建 session，不更新 last_login_at。
     *
     * 用途：改密路径需要先验旧密码；不能复用 [login] 否则会污染 session 表 + 审计。
     */
    public fun verifyPassword(id: Long, password: String): Boolean {
        val hash = readPasswordHash(id) ?: return false
        return PasswordHasher.verify(password, hash)
    }

    /**
     * 校验 session token：命中且未过期返回 [Account] 并刷新 `last_used_at`；
     * 未命中 / 已过期都返回 null（过期会顺便删掉这条 session）。
     */
    public fun lookupSession(token: String): Account? {
        if (token.length !in 32..128) return null
        val now = System.currentTimeMillis()
        val cutoff = now - sessionIdleMillis
        dataSource.connection.use { conn ->
            // 单条 SELECT JOIN：拿 account 字段 + last_used_at 一起判断
            conn.prepareStatement(
                """
                SELECT a.id, a.username, a.role, a.created_at, a.last_login_at, s.last_used_at
                FROM xkbot_web_sessions s
                INNER JOIN xkbot_web_accounts a ON a.id = s.account_id
                WHERE s.token = ?
                """.trimIndent(),
            ).use { ps ->
                ps.setString(1, token)
                ps.executeQuery().use { rs ->
                    if (!rs.next()) return null
                    val lastUsed = rs.getLong("last_used_at")
                    if (lastUsed < cutoff) {
                        // 过期：删除 session 后返回 null
                        deleteSession(token)
                        return null
                    }
                    val account = rowToAccount(rs)
                    // 刷新 last_used_at（独立连接避免事务嵌套）
                    touchSession(token, now)
                    return account
                }
            }
        }
    }

    private fun touchSession(token: String, now: Long) {
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                "UPDATE xkbot_web_sessions SET last_used_at = ? WHERE token = ?",
            ).use { ps ->
                ps.setLong(1, now)
                ps.setString(2, token)
                ps.executeUpdate()
            }
        }
    }

    public fun deleteSession(token: String): Boolean {
        dataSource.connection.use { conn ->
            conn.prepareStatement("DELETE FROM xkbot_web_sessions WHERE token = ?").use { ps ->
                ps.setString(1, token)
                return ps.executeUpdate() > 0
            }
        }
    }

    /** 启动时清一次过期 session。返回清理条数（仅日志用途）。 */
    public fun purgeExpiredSessions(): Int {
        val cutoff = System.currentTimeMillis() - sessionIdleMillis
        dataSource.connection.use { conn ->
            conn.prepareStatement("DELETE FROM xkbot_web_sessions WHERE last_used_at < ?").use { ps ->
                ps.setLong(1, cutoff)
                val n = ps.executeUpdate()
                if (n > 0) logger.info("清理过期 session {} 条", n)
                return n
            }
        }
    }

    // -- helpers --

    private fun rowToAccount(rs: ResultSet): Account {
        val lastLoginRaw = rs.getLong("last_login_at")
        val lastLogin = if (rs.wasNull()) null else lastLoginRaw
        return Account(
            id = rs.getLong("id"),
            username = rs.getString("username"),
            role = rs.getString("role"),
            createdAt = rs.getLong("created_at"),
            lastLoginAt = lastLogin,
        )
    }

    private fun newToken(): String {
        val bytes = ByteArray(32).also(rng::nextBytes)
        return HexFormat.of().formatHex(bytes)
    }

    private fun validateUsername(username: String) {
        require(USERNAME_REGEX.matches(username)) {
            "用户名格式非法：仅允许字母 / 数字 / _ / -，长度 3–30"
        }
    }

    private fun validatePassword(password: String) {
        require(password.length >= MIN_PASSWORD_LEN) {
            "密码长度至少 $MIN_PASSWORD_LEN 位"
        }
    }

    private fun validateRole(role: String) {
        require(role == ROLE_ADMIN || role == ROLE_USER) {
            "非法角色：$role（仅支持 $ROLE_ADMIN / $ROLE_USER）"
        }
    }
}

/** 账号快照；不含 password_hash。 */
public data class Account(
    public val id: Long,
    public val username: String,
    public val role: String,
    public val createdAt: Long,
    public val lastLoginAt: Long?,
) {
    public val isAdmin: Boolean get() = role == AccountStore.ROLE_ADMIN
}

public sealed interface LoginResult {
    public data class Success(public val account: Account, public val sessionToken: String) : LoginResult
    public data object Failure : LoginResult
}

public class DuplicateUsernameException(username: String) :
    RuntimeException("用户名已存在: $username")
