package top.zoyn.xkbot.web.auth

import org.slf4j.LoggerFactory
import javax.sql.DataSource

/**
 * IP 白名单存储：静态规则（config）+ 动态规则（H2 持久化，命令可增删）合并。
 *
 * 语义：
 * - **静态 + 动态都空 → 放行所有**（不启用白名单，向后兼容、避免全新部署把人锁死）
 * - 一旦存在任意规则 → 白名单生效，名单外来源被拒；但 **loopback（127.0.0.1 / ::1）
 *   永久放行**，保证 SSH 隧道 / 本机访问不被锁死
 *
 * 动态规则持久化到 H2 表 `xkbot_web_ip_allow`，复用账号体系的同一 DataSource，
 * 重启不丢。增删后重建内存快照（[snapshot] volatile），[isAllowed] 无锁读。
 *
 * 线程安全：写操作（[add]/[remove]）在 [lock] 下串行 + 重建快照；读走 volatile 快照。
 */
public class IpAllowStore(
    private val dataSource: DataSource,
    staticRules: List<String>,
) {
    private val logger = LoggerFactory.getLogger(IpAllowStore::class.java)
    private val lock = Any()

    /** config 里的静态规则（不可删，只能改配置文件 + 重启）。 */
    private val staticRules: List<String> = staticRules.map { it.trim() }.filter { it.isNotEmpty() }

    /** 合并后的当前快照：静态 + 动态。volatile 让 [isAllowed] 无锁读到最新值。 */
    @Volatile
    private var snapshot: IpAllowList = IpAllowList.of(emptyList())

    /** 当前是否处于"放行所有"状态（静态 + 动态都空）。 */
    public val allowAll: Boolean get() = snapshot.allowAll

    init {
        ensureSchema()
        rebuild()
    }

    private fun ensureSchema() {
        dataSource.connection.use { conn ->
            conn.autoCommit = true
            conn.createStatement().use { stmt ->
                stmt.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS xkbot_web_ip_allow (
                        ip VARCHAR(64) NOT NULL PRIMARY KEY,
                        added_at BIGINT NOT NULL,
                        added_by VARCHAR(64)
                    )
                    """.trimIndent(),
                )
            }
        }
    }

    /**
     * 校验来源 IP 是否放行。
     * - 放行所有时（无任何规则）→ true
     * - 否则 loopback 永久放行；其余按合并规则匹配
     */
    public fun isAllowed(ip: String): Boolean {
        val snap = snapshot
        if (snap.allowAll) return true
        if (isLoopback(ip)) return true
        return snap.isAllowed(ip)
    }

    /**
     * 添加一条动态规则（精确 IP 或 CIDR）。
     *
     * @return [AddResult]：成功 / 格式非法 / 已存在
     */
    public fun add(rule: String, addedBy: String?): AddResult {
        val trimmed = rule.trim()
        if (!IpAllowList.isValidRule(trimmed)) return AddResult.INVALID
        synchronized(lock) {
            val affected = dataSource.connection.use { conn ->
                conn.prepareStatement(
                    "INSERT INTO xkbot_web_ip_allow(ip, added_at, added_by) " +
                        "SELECT ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM xkbot_web_ip_allow WHERE ip = ?)",
                ).use { ps ->
                    ps.setString(1, trimmed)
                    ps.setLong(2, System.currentTimeMillis())
                    ps.setString(3, addedBy)
                    ps.setString(4, trimmed)
                    ps.executeUpdate()
                }
            }
            if (affected == 0) return AddResult.ALREADY_EXISTS
            rebuild()
            logger.info("IP 白名单新增动态规则 {}（by {}）", trimmed, addedBy ?: "?")
            return AddResult.OK
        }
    }

    /**
     * 移除一条动态规则。静态规则（config）不可通过本方法删除。
     *
     * @return true 表示确实删掉了一条动态规则；false 表示不存在（或它是静态规则）
     */
    public fun remove(rule: String): Boolean {
        val trimmed = rule.trim()
        synchronized(lock) {
            val affected = dataSource.connection.use { conn ->
                conn.prepareStatement("DELETE FROM xkbot_web_ip_allow WHERE ip = ?").use { ps ->
                    ps.setString(1, trimmed)
                    ps.executeUpdate()
                }
            }
            if (affected == 0) return false
            rebuild()
            logger.info("IP 白名单移除动态规则 {}", trimmed)
            return true
        }
    }

    /** 列出当前所有规则（静态 + 动态），用于命令展示。 */
    public fun list(): Listing {
        val dynamic = synchronized(lock) { loadDynamic() }
        return Listing(staticRules = staticRules, dynamicRules = dynamic)
    }

    private fun rebuild() {
        val dynamic = loadDynamic()
        snapshot = IpAllowList.of(staticRules + dynamic)
    }

    private fun loadDynamic(): List<String> {
        dataSource.connection.use { conn ->
            conn.prepareStatement("SELECT ip FROM xkbot_web_ip_allow ORDER BY added_at ASC").use { ps ->
                ps.executeQuery().use { rs ->
                    val list = mutableListOf<String>()
                    while (rs.next()) list += rs.getString(1)
                    return list
                }
            }
        }
    }

    private fun isLoopback(ip: String): Boolean {
        val s = ip.trim().removePrefix("[").substringBefore("]").substringBefore("%")
        return s == "127.0.0.1" || s.startsWith("127.") || s == "::1" || s == "0:0:0:0:0:0:0:1"
    }

    public enum class AddResult { OK, INVALID, ALREADY_EXISTS }

    public data class Listing(
        public val staticRules: List<String>,
        public val dynamicRules: List<String>,
    )
}
