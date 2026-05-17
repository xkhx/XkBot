package top.zoyn.xkbot.storage

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.flywaydb.core.Flyway
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.storage.KeyValueStore
import top.zoyn.xkbot.api.storage.StorageService
import top.zoyn.xkbot.config.DatabaseConfig
import javax.sql.DataSource

/**
 * 基于 HikariCP 的 [StorageService] 实现。
 *
 * - 启动时构造主连接池（默认 H2 file 模式）。
 * - 调用 [migrate] 跑 Flyway，目录 `db/migration/xkbot/`（暂为空 baseline）。
 * - [pluginDataSource] 第一版直接复用主数据源；schema 隔离留待二期。
 */
public class HikariStorageService(
    private val config: DatabaseConfig,
) : StorageService, AutoCloseable {

    private val logger = LoggerFactory.getLogger(HikariStorageService::class.java)
    private val main: HikariDataSource = build()
    private val keyValue: SqlKeyValueStore = SqlKeyValueStore(main).also { it.ensureSchema() }

    init {
        logger.info("初始化数据库连接池：driver={} url={}", config.driver, config.url)
    }

    /** 跑一次 Flyway。 */
    public fun migrate() {
        Flyway.configure(this.javaClass.classLoader)
            .dataSource(main)
            .locations("classpath:db/migration/xkbot")
            .baselineOnMigrate(true)
            .load()
            .migrate()
    }

    override fun dataSource(): DataSource = main

    override fun pluginDataSource(pluginId: String): DataSource = main

    override fun kv(): KeyValueStore = keyValue

    override fun close() {
        main.close()
    }

    private fun build(): HikariDataSource {
        val cfg = HikariConfig().apply {
            jdbcUrl = config.url
            username = config.user
            password = config.password
            maximumPoolSize = config.pool.maxSize
            idleTimeout = config.pool.idleTimeoutMillis
            poolName = "xkbot-main"
            driverClassName = driverClassFor(config.driver)
        }
        return HikariDataSource(cfg)
    }

    private fun driverClassFor(driver: String): String = when (driver.lowercase()) {
        "h2" -> "org.h2.Driver"
        "sqlite" -> "org.sqlite.JDBC"
        "mysql" -> "com.mysql.cj.jdbc.Driver"
        "postgresql", "postgres" -> "org.postgresql.Driver"
        else -> error("未支持的数据库 driver: $driver")
    }
}

/** 内部 KV 存储：单表 `xkbot_kv(k, v, updated_at)`。 */
internal class SqlKeyValueStore(private val ds: DataSource) : KeyValueStore {

    fun ensureSchema() {
        ds.connection.use { conn ->
            conn.createStatement().use { stmt ->
                stmt.executeUpdate(
                    """
                    CREATE TABLE IF NOT EXISTS xkbot_kv (
                        k VARCHAR(255) PRIMARY KEY,
                        v VARBINARY(65535) NOT NULL,
                        updated_at TIMESTAMP NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }
    }

    override suspend fun get(key: String): ByteArray? = withContext(Dispatchers.IO) {
        ds.connection.use { conn ->
            conn.prepareStatement("SELECT v FROM xkbot_kv WHERE k = ?").use { ps ->
                ps.setString(1, key)
                ps.executeQuery().use { rs ->
                    if (rs.next()) rs.getBytes(1) else null
                }
            }
        }
    }

    override suspend fun put(key: String, value: ByteArray): Unit = withContext(Dispatchers.IO) {
        ds.connection.use { conn ->
            conn.prepareStatement(
                "MERGE INTO xkbot_kv (k, v, updated_at) KEY(k) VALUES (?, ?, CURRENT_TIMESTAMP)"
            ).use { ps ->
                ps.setString(1, key)
                ps.setBytes(2, value)
                ps.executeUpdate()
            }
        }
    }

    override suspend fun remove(key: String): Boolean = withContext(Dispatchers.IO) {
        ds.connection.use { conn ->
            conn.prepareStatement("DELETE FROM xkbot_kv WHERE k = ?").use { ps ->
                ps.setString(1, key)
                ps.executeUpdate() > 0
            }
        }
    }

    override suspend fun list(prefix: String): List<String> = withContext(Dispatchers.IO) {
        ds.connection.use { conn ->
            conn.prepareStatement("SELECT k FROM xkbot_kv WHERE k LIKE ? ORDER BY k").use { ps ->
                ps.setString(1, prefix + "%")
                ps.executeQuery().use { rs ->
                    buildList { while (rs.next()) add(rs.getString(1)) }
                }
            }
        }
    }
}
