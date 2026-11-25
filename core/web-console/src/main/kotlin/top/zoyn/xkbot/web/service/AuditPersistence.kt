package top.zoyn.xkbot.web.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import javax.sql.DataSource

/**
 * 关键安全事件的审计持久化层。
 *
 * 与 [AuditLogService] 内存环形缓冲互补：内存负责前端实时面板，本类负责"安全事件落盘"，
 * 重启不丢、可事后追溯。仅落盘 [SECURITY_EVENT_PREFIXES] 白名单内的 type 前缀，避免
 * 把 plugin.reload 等高频但非安全的操作也写入。
 *
 * 双重容量保护：
 * 1. **时间维度**：保留最近 [retentionDays]（默认 30 天），启动时 + 每天调 [purgeOld] 清理
 * 2. **行数维度兜底**：单表上限 [maxRows]（默认 100k），超过则按 time_ms ASC 删旧。
 *    防止被扫描器瞬间灌爆几千条 auth.fail 撑爆表
 *
 * 写入策略：[record] 异步执行，业务路径不受 DB IO 影响；写入失败仅 warn 不抛。
 */
public class AuditPersistence(
    private val dataSource: DataSource,
    parentScope: CoroutineScope,
    public val retentionDays: Long = 30,
    public val maxRows: Long = 100_000,
) {
    public companion object {
        public const val DEFAULT_LIMIT: Int = 200
        public const val MAX_LIMIT: Int = 500

        /** 仅这些 type 前缀的事件会落盘。其它走内存环形即可。 */
        public val SECURITY_EVENT_PREFIXES: List<String> = listOf(
            "auth.",
            "account.login",
            "account.password",
            "account.create",
            "account.delete",
            "account.role",
            "account.session.revoke",
            "web.ip.",
        )

        public fun isSecurityEvent(type: String): Boolean =
            SECURITY_EVENT_PREFIXES.any { type.startsWith(it) }
    }

    private val logger = LoggerFactory.getLogger(AuditPersistence::class.java)
    private val supervisor = SupervisorJob(parentScope.coroutineContext[Job])
    private val scope = CoroutineScope(parentScope.coroutineContext + supervisor)

    init {
        ensureSchema()
        runCatching { purgeOld() }
            .onFailure { logger.warn("启动期清理老审计条目失败", it) }
    }

    private fun ensureSchema() {
        dataSource.connection.use { conn ->
            conn.autoCommit = true
            conn.createStatement().use { stmt ->
                stmt.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS xkbot_web_audit (
                        id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                        time_ms BIGINT NOT NULL,
                        source VARCHAR(32) NOT NULL,
                        type VARCHAR(64) NOT NULL,
                        target VARCHAR(512) NOT NULL,
                        ok BOOLEAN NOT NULL,
                        message VARCHAR(1024),
                        actor VARCHAR(64)
                    )
                    """.trimIndent(),
                )
                ensureActorColumn(conn)
                stmt.executeUpdate(
                    "CREATE INDEX IF NOT EXISTS idx_xkbot_web_audit_time " +
                        "ON xkbot_web_audit(time_ms)",
                )
                stmt.executeUpdate(
                    "CREATE INDEX IF NOT EXISTS idx_xkbot_web_audit_type " +
                        "ON xkbot_web_audit(type)",
                )
            }
        }
    }

    /**
     * 旧库迁移：v2 之前的表没有 `actor` 列。
     *
     * 先探测列是否存在，不存在再 `ALTER TABLE ... ADD COLUMN`；不用 `ADD COLUMN IF NOT EXISTS`
     * 是因为 MySQL 不支持该语法（H2 / MariaDB 支持），探测写法对三者都兼容。
     */
    private fun ensureActorColumn(conn: java.sql.Connection) {
        val exists = runCatching {
            conn.createStatement().use { it.executeQuery("SELECT actor FROM xkbot_web_audit WHERE 1=0").close() }
        }.isSuccess
        if (exists) return
        conn.createStatement().use { it.executeUpdate("ALTER TABLE xkbot_web_audit ADD COLUMN actor VARCHAR(64)") }
        logger.info("审计持久化：已为 xkbot_web_audit 补充 actor 列")
    }

    /**
     * 异步写入一条审计事件。
     *
     * 不阻塞调用方；写入失败仅 warn。
     * 调用方应当先调 [isSecurityEvent] 过滤再调本方法（[AuditLogService.record] 已自动判断）。
     */
    public fun record(entry: AuditEntry) {
        scope.launch(Dispatchers.IO) {
            runCatching { insert(entry) }
                .onFailure { logger.warn("审计持久化写入失败 type={} target={}", entry.type, entry.target, it) }
            // 行数兜底：每次写入后异步触发，避免业务路径感知
            runCatching { enforceRowCap() }
                .onFailure { logger.warn("审计持久化行数兜底失败", it) }
        }
    }

    private fun insert(entry: AuditEntry) {
        dataSource.connection.use { conn ->
            conn.prepareStatement(
                """
                INSERT INTO xkbot_web_audit(time_ms, source, type, target, ok, message, actor)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
            ).use { ps ->
                ps.setLong(1, entry.timeMs)
                ps.setString(2, entry.source.take(32))
                ps.setString(3, entry.type.take(64))
                ps.setString(4, entry.target.take(512))
                ps.setBoolean(5, entry.ok)
                ps.setString(6, entry.message.take(1024))
                ps.setString(7, entry.actor?.take(64))
                ps.executeUpdate()
            }
        }
    }

    /**
     * 按时间维度清理：删除超过 [retentionDays] 天的条目。
     * 启动时跑一次 + 调用方可定时调用。
     */
    public fun purgeOld(): Int {
        val cutoff = System.currentTimeMillis() - retentionDays * 24 * 3600 * 1000
        dataSource.connection.use { conn ->
            conn.prepareStatement("DELETE FROM xkbot_web_audit WHERE time_ms < ?").use { ps ->
                ps.setLong(1, cutoff)
                val n = ps.executeUpdate()
                if (n > 0) logger.info("审计持久化：清理 {} 条 {} 天前的条目", n, retentionDays)
                return n
            }
        }
    }

    /**
     * 按行数兜底：超过 [maxRows] 时删最早的若干条。仅在 [record] 写入后触发，
     * 单次至多删 [maxRows] / 10 条，避免单次清理阻塞太久。
     */
    private fun enforceRowCap() {
        dataSource.connection.use { conn ->
            val total = conn.prepareStatement("SELECT COUNT(*) FROM xkbot_web_audit").use { ps ->
                ps.executeQuery().use { rs -> rs.next(); rs.getLong(1) }
            }
            if (total <= maxRows) return
            val deleteCap = (maxRows / 10).coerceAtLeast(100)
            val toDelete = (total - maxRows).coerceAtMost(deleteCap)
            // 删最早的 toDelete 条：用子查询拿 id 列表
            conn.prepareStatement(
                """
                DELETE FROM xkbot_web_audit
                WHERE id IN (
                    SELECT id FROM xkbot_web_audit ORDER BY time_ms ASC LIMIT ?
                )
                """.trimIndent(),
            ).use { ps ->
                ps.setLong(1, toDelete)
                val n = ps.executeUpdate()
                if (n > 0) logger.info("审计持久化：行数兜底清理 {} 条（当前 total={} max={}）", n, total, maxRows)
            }
        }
    }

    /**
     * 查询持久化审计条目（按时间倒序），用于 Web 控制台审计页持久化 tab。
     *
     * @param limit 单页条数，0 / 负数视为 [DEFAULT_LIMIT]，封顶 [MAX_LIMIT]
     * @param offset 跳过的条数，默认 0
     * @param typePrefix 按 type 前缀过滤；空串不过滤
     * @param query 在 target / message 做大小写不敏感包含；空串不过滤
     */
    public fun query(
        limit: Int = DEFAULT_LIMIT,
        offset: Int = 0,
        typePrefix: String = "",
        query: String = "",
    ): List<AuditEntry> {
        val effectiveLimit = (if (limit <= 0) DEFAULT_LIMIT else limit).coerceAtMost(MAX_LIMIT)
        val effectiveOffset = offset.coerceAtLeast(0)

        // 用动态 SQL 构造，参数化查询防注入
        val sql = StringBuilder(
            "SELECT id, time_ms, source, type, target, ok, message, actor FROM xkbot_web_audit WHERE 1=1",
        )
        val params = mutableListOf<Any>()
        if (typePrefix.isNotEmpty()) {
            sql.append(" AND type LIKE ?")
            params += typePrefix + "%"
        }
        if (query.isNotEmpty()) {
            sql.append(" AND (LOWER(target) LIKE ? OR LOWER(message) LIKE ?)")
            val like = "%" + query.lowercase() + "%"
            params += like
            params += like
        }
        sql.append(" ORDER BY time_ms DESC LIMIT ? OFFSET ?")
        params += effectiveLimit
        params += effectiveOffset

        dataSource.connection.use { conn ->
            conn.prepareStatement(sql.toString()).use { ps ->
                params.forEachIndexed { idx, v ->
                    when (v) {
                        is String -> ps.setString(idx + 1, v)
                        is Int -> ps.setInt(idx + 1, v)
                        else -> ps.setObject(idx + 1, v)
                    }
                }
                ps.executeQuery().use { rs ->
                    val list = mutableListOf<AuditEntry>()
                    while (rs.next()) {
                        list += AuditEntry(
                            id = rs.getLong("id"),
                            timeMs = rs.getLong("time_ms"),
                            source = rs.getString("source"),
                            type = rs.getString("type"),
                            target = rs.getString("target"),
                            ok = rs.getBoolean("ok"),
                            message = rs.getString("message").orEmpty(),
                            actor = rs.getString("actor"),
                        )
                    }
                    return list
                }
            }
        }
    }
}
