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
 * 2. [migrateOnFirstRun] 在 accounts 空表且 [adminTokenForMigration] 为非默认值时创建首个 admin 账号；
 *    默认值时不建账号，交给 [FirstRunSetup]（安装码 + 初始化页）由用户自己设置管理员
 * 3. [purgeExpiredSessions] 启动时清一次老 session（30 天 idle）
 *
 * 线程安全：所有方法都在每次调用时从 DataSource 申请新连接、立即归还；不持有连接状态。
 */
public class AccountStore(
    private val dataSource: DataSource,
    /**
     * 仅供首启迁移使用：accounts 空表 + 此值非默认 `change-me` / 非空时，以本值作密码创建
     * admin 账号（兼容脚本部署）；为默认值时不建账号，见 [needsSetup]。
     */
    private val adminTokenForMigration: String,
    /** session 空闲有效期；会话 Cookie 的 Max-Age 与它一致。 */
    public val sessionIdleMillis: Long = DEFAULT_SESSION_IDLE_MILLIS,
) {

    public companion object {
        public const val DEFAULT_SESSION_IDLE_MILLIS: Long = 30L * 24 * 60 * 60 * 1000

        /** `web-console.admin-token` 的默认值；保持它（或留空）时首次启动走初始化页。 */
        public const val DEFAULT_ADMIN_TOKEN: String = "change-me"

        /** 用户名校验：3–30 字符，仅 `[a-zA-Z0-9_-]`。 */
        public val USERNAME_REGEX: Regex = Regex("[a-zA-Z0-9_-]{3,30}")
        public const val MIN_PASSWORD_LEN: Int = 10

        public const val ROLE_SUPERADMIN: String = "superadmin"
        public const val ROLE_ADMIN: String = "admin"
        public const val ROLE_USER: String = "user"

        /** 三级权限的可写顺序（值越大权限越高），用于 [canManage] 判定。 */
        public val ROLE_RANK: Map<String, Int> = mapOf(
            ROLE_USER to 1,
            ROLE_ADMIN to 2,
            ROLE_SUPERADMIN to 3,
        )

        /**
         * 弱密码黑名单。常见前 N 名 + 项目相关弱口令。
         * 命中即拒；大小写不敏感（[validatePassword] 内部 lowercase 后比对）。
         */
        public val WEAK_PASSWORDS: Set<String> = setOf(
            "password", "password1", "password123",
            "12345678", "123456789", "1234567890",
            "qwerty123", "qwertyuiop",
            "letmein123", "letmeinpls",
            "admin1234", "adminadmin", "administrator",
            "iloveyou", "welcome123", "monkey123",
            "abcd1234", "abcdefgh", "11111111", "00000000",
            "xkbot1234", "xkbotxkbot", "changeme123", "change-me",
        )

        /** 占位 hash，用于"用户不存在"时跑一次 verify 抹平计时差。 */
        private val DUMMY_HASH: String = PasswordHasher.hash("xkbot-timing-attack-dummy-credential")
    }

    private val logger = LoggerFactory.getLogger(AccountStore::class.java)
    private val rng = SecureRandom()

    init {
        ensureSchema()
        migrateOnFirstRun()
        promoteAdminsToSuperadminIfNone()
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
                // session id 列：让前端列出/吊销 session 时用 id 而非完整 token，
                // 避免 token 经接口外泄。老库通过 ALTER 添加；新库已含。
                // 用 ALTER ... ADD COLUMN IF NOT EXISTS（H2 / PostgreSQL 支持；MySQL 8.0.29+ 支持）。
                // 老 session 由数据库自动赋值新 id，无需迁移脚本。
                runCatching {
                    stmt.executeUpdate(
                        "ALTER TABLE xkbot_web_sessions ADD COLUMN IF NOT EXISTS id BIGINT AUTO_INCREMENT",
                    )
                }
                stmt.executeUpdate(
                    "CREATE UNIQUE INDEX IF NOT EXISTS idx_xkbot_web_sessions_id " +
                        "ON xkbot_web_sessions(id)",
                )
            }
        }
    }

    /**
     * accounts 空表且 [adminTokenForMigration] 为非默认值时，以它作密码创建首个 admin 账号
     * （角色 superadmin），兼容脚本部署和从旧版 token 鉴权升级的用户。
     *
     * 默认值（`change-me` / 空）时不建账号：由 [FirstRunSetup] 生成安装码，用户在初始化页
     * 自己设置管理员用户名和密码（[createFirstSuperadmin]）。
     *
     * 多次启动幂等：表非空直接跳过。
     */
    private fun migrateOnFirstRun() {
        if (countAccounts() > 0) return
        val token = adminTokenForMigration
        if (token.isBlank() || token == DEFAULT_ADMIN_TOKEN) return

        val now = System.currentTimeMillis()
        // 不走 validatePassword：老 token 未必满足新密码策略，下次改密时再强制升级
        val hash = PasswordHasher.hash(token)
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                """
                INSERT INTO xkbot_web_accounts(username, password_hash, role, created_at)
                VALUES (?, ?, ?, ?)
                """.trimIndent(),
            ).use { ps ->
                ps.setString(1, "admin")
                ps.setString(2, hash)
                ps.setString(3, ROLE_SUPERADMIN)
                ps.setLong(4, now)
                ps.executeUpdate()
            }
        }
        logger.info(
            "首次启动：已复用现有 admin-token 创建首个 admin 账号。" +
                "请用 admin / <你的 admin-token> 登录后立即修改密码。",
        )
    }

    // -- first-run setup --

    /** 账号表是否为空（需要走首次初始化）。 */
    public fun needsSetup(): Boolean = countAccounts() == 0

    /**
     * 清空全部 Web 账号与会话（一个事务），用于 `/web reset confirm` 回到首次初始化。
     *
     * @return 被删除的账号数
     */
    @Synchronized
    public fun wipeAllAccounts(): Int {
        dataSource.connection.use { conn ->
            conn.autoCommit = false
            try {
                val removed = conn.createStatement().use { stmt ->
                    stmt.executeQuery("SELECT COUNT(*) FROM xkbot_web_accounts").use { rs ->
                        rs.next(); rs.getInt(1)
                    }
                }
                conn.createStatement().use { it.executeUpdate("DELETE FROM xkbot_web_sessions") }
                conn.createStatement().use { it.executeUpdate("DELETE FROM xkbot_web_accounts") }
                conn.commit()
                return removed
            } catch (t: Throwable) {
                runCatching { conn.rollback() }
                throw t
            } finally {
                conn.autoCommit = true
            }
        }
    }

    /**
     * 首次初始化：账号表为空时创建第一个 superadmin。
     *
     * 加锁并在锁内复查表是否为空，防止两个并发请求各建出一个 superadmin。
     *
     * @return 新账号；表已非空返回 null
     * @throws IllegalArgumentException 用户名 / 密码不符合规则（同 [createAccount]）
     */
    @Synchronized
    public fun createFirstSuperadmin(username: String, password: String): Account? {
        if (countAccounts() > 0) return null
        return createAccount(username, password, ROLE_SUPERADMIN)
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
        validatePassword(username = username, password = password)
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
        // 按 id 查 username 用于"密码不能含用户名"校验；账号不存在时 username 传 null 即跳过该规则
        val username = getById(id)?.username
        validatePassword(username = username, password = newPassword)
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

    /**
     * 统计"管理员级别"账号总数（admin + superadmin）。
     *
     * 命名保留 `countAdmins` 以兼容老调用方；语义上"管理员"自三级角色起同时包含 admin
     * 与 superadmin。需要单独统计最高级时用 [countSuperadmins]。
     */
    public fun countAdmins(): Int {
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                "SELECT COUNT(*) FROM xkbot_web_accounts WHERE role IN (?, ?)",
            ).use { ps ->
                ps.setString(1, ROLE_ADMIN)
                ps.setString(2, ROLE_SUPERADMIN)
                ps.executeQuery().use { rs -> rs.next(); return rs.getInt(1) }
            }
        }
    }

    /** 统计 superadmin 数量；防自锁逻辑用——至少要保留一个 superadmin。 */
    public fun countSuperadmins(): Int {
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                "SELECT COUNT(*) FROM xkbot_web_accounts WHERE role = ?",
            ).use { ps ->
                ps.setString(1, ROLE_SUPERADMIN)
                ps.executeQuery().use { rs -> rs.next(); return rs.getInt(1) }
            }
        }
    }

    /**
     * 升级迁移：当前部署若**没有任何 superadmin** 但**有 admin**，把所有 admin 升级为
     * superadmin。
     *
     * 触发场景：从 v1.x（仅有 admin/user 两级）升级到含 superadmin 三级版本。
     * 旧库里的 admin 若不升级就成了"二级管理员"，导致整个系统无人能管理 admin 账号。
     *
     * 幂等：只要库里已经有 superadmin 就跳过，不会反复改动。
     */
    private fun promoteAdminsToSuperadminIfNone() {
        if (countSuperadmins() > 0) return
        dataSource.connection.use { conn ->
            val updated = conn.prepareStatement(
                "UPDATE xkbot_web_accounts SET role = ? WHERE role = ?",
            ).use { ps ->
                ps.setString(1, ROLE_SUPERADMIN)
                ps.setString(2, ROLE_ADMIN)
                ps.executeUpdate()
            }
            if (updated > 0) {
                logger.info(
                    "升级迁移：检测到 0 个 superadmin，已把 {} 个 admin 升级为 superadmin。" +
                        "如需恢复某账号为普通管理员，请用 superadmin 登录后改回。",
                    updated,
                )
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

    /**
     * 列出指定账号的活跃 session（last_used_at 在 idle 窗口内）。
     *
     * 仅返回 `id` 而非 `token`，让前端能列出/吊销而无需暴露完整凭证；id 由数据库自增列产生，
     * 用 `(id AND account_id)` 双条件做后续 [revokeSessionById] 校验防越权。
     */
    public fun listActiveSessions(accountId: Long): List<SessionInfo> {
        val cutoff = System.currentTimeMillis() - sessionIdleMillis
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                """
                SELECT id, created_at, last_used_at, user_agent, remote_addr
                FROM xkbot_web_sessions
                WHERE account_id = ? AND last_used_at >= ?
                ORDER BY last_used_at DESC
                """.trimIndent(),
            ).use { ps ->
                ps.setLong(1, accountId)
                ps.setLong(2, cutoff)
                ps.executeQuery().use { rs ->
                    val list = mutableListOf<SessionInfo>()
                    while (rs.next()) {
                        list += SessionInfo(
                            id = rs.getLong("id"),
                            createdAt = rs.getLong("created_at"),
                            lastUsedAt = rs.getLong("last_used_at"),
                            userAgent = rs.getString("user_agent"),
                            remoteAddr = rs.getString("remote_addr"),
                        )
                    }
                    return list
                }
            }
        }
    }

    /**
     * 按 token 反查 session 的 id。前端调 GET 列表时拿 id 列表，但要标记"当前设备"，
     * 需要把当前 session token 反查出 id 再做比对。返回 null = token 不存在或已过期。
     */
    public fun lookupSessionId(token: String): Long? {
        if (token.length !in 32..128) return null
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                "SELECT id FROM xkbot_web_sessions WHERE token = ?",
            ).use { ps ->
                ps.setString(1, token)
                ps.executeQuery().use { rs ->
                    if (!rs.next()) return null
                    return rs.getLong("id")
                }
            }
        }
    }

    /**
     * 吊销指定 id 的 session。带 [accountId] 双条件校验：只能删自己的 session，
     * 防止越权吊销别人的设备登录。返回 true 表示确实删了一条；false 表示不存在或越权。
     */
    public fun revokeSessionById(id: Long, accountId: Long): Boolean {
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                "DELETE FROM xkbot_web_sessions WHERE id = ? AND account_id = ?",
            ).use { ps ->
                ps.setLong(1, id)
                ps.setLong(2, accountId)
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
        validatePassword(username = null, password = password)
    }

    /**
     * 密码强度校验。规则：
     * 1. 长度 ≥ [MIN_PASSWORD_LEN]（10 位）
     * 2. 至少包含两类字符（小写 / 大写 / 数字 / 符号）
     * 3. 不在 [WEAK_PASSWORDS] 黑名单中（大小写不敏感）
     * 4. 不能等于用户名 / 不能完全包含用户名（大小写不敏感，仅在 [username] 非 null 时检查）
     *
     * **兼容性**：仅在 [createAccount] / [updatePassword] 调用，**不**在 [login] 路径强制；
     * 已存在的弱密码下次改密时才会被强制升级，避免老用户被锁外面。
     *
     * @throws IllegalArgumentException 校验失败时抛出，message 明确指出问题
     */
    private fun validatePassword(username: String?, password: String) {
        require(password.length >= MIN_PASSWORD_LEN) {
            "密码长度至少 $MIN_PASSWORD_LEN 位"
        }

        val classCount = listOf(
            password.any { it.isLowerCase() },
            password.any { it.isUpperCase() },
            password.any { it.isDigit() },
            password.any { !it.isLetterOrDigit() },
        ).count { it }
        require(classCount >= 2) {
            "密码必须至少包含小写 / 大写 / 数字 / 符号 中的任两类"
        }

        val lower = password.lowercase()
        require(lower !in WEAK_PASSWORDS) {
            "密码过于常见，请换一个不易被猜中的"
        }

        if (username != null) {
            val u = username.lowercase()
            require(u != lower) { "密码不能与用户名相同" }
            // 仅对 ≥ 4 位用户名做包含检查；短用户名（如 "abc" / "bot"）出现在密码里太常见，
            // 强制拒绝会让用户难以选合理密码
            require(u.length < 4 || u !in lower) { "密码不能完全包含用户名" }
        }
    }

    private fun validateRole(role: String) {
        require(role in ROLE_RANK) {
            "非法角色：$role（仅支持 $ROLE_USER / $ROLE_ADMIN / $ROLE_SUPERADMIN）"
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
    /**
     * 是否管理员级别（admin 或 superadmin）。保持向后兼容：原有 `verifyAdmin` 路由
     * 对 superadmin 自动放行，因为 superadmin 是 admin 的超集。
     */
    public val isAdmin: Boolean get() = role == AccountStore.ROLE_ADMIN || role == AccountStore.ROLE_SUPERADMIN

    /** 是否最高级超级管理员；账号管理路由用此细分判断越级。 */
    public val isSuperadmin: Boolean get() = role == AccountStore.ROLE_SUPERADMIN
}

public sealed interface LoginResult {
    public data class Success(public val account: Account, public val sessionToken: String) : LoginResult
    public data object Failure : LoginResult
}

public class DuplicateUsernameException(username: String) :
    RuntimeException("用户名已存在: $username")

/**
 * 单条 session 的只读快照，用于前端"我的活跃设备"列表。
 *
 * **不含 token**：避免凭证经接口外泄；前端用 [id] 做后续吊销操作。
 */
public data class SessionInfo(
    public val id: Long,
    public val createdAt: Long,
    public val lastUsedAt: Long,
    public val userAgent: String?,
    public val remoteAddr: String?,
)
