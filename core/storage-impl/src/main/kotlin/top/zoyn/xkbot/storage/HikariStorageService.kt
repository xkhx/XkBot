package top.zoyn.xkbot.storage

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.upsert
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.storage.KeyValueStore
import top.zoyn.xkbot.api.storage.StorageService
import top.zoyn.xkbot.config.DatabaseConfig
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.sql.DataSource

/**
 * 基于 HikariCP + Exposed 1.0 的 [StorageService] 实现。
 *
 * 启动顺序: 
 * 1. 构造 main HikariDataSource（默认 H2 file 模式）。
 * 2. 跑 Flyway 框架基线（V1 留空，仅供未来 ALTER 演进；DDL 由 Exposed 维护）。
 * 3. `Database.connect(main)` 后用 [SchemaUtils.create] 建出 [KvTable]。
 *
 * - [pluginDataSource] 在 H2 / PostgreSQL 下用 [SchemaScopedDataSource] 真隔离；
 *   MySQL / SQLite 退回主数据源 + 启动时 warn（按 PLAN §6.6 风险条记录）。
 * - [kv] 通过 [ExposedKeyValueStore] 走 Exposed 的跨 dialect upsert/select/delete。
 */
public class HikariStorageService(
    private val config: DatabaseConfig,
) : StorageService, AutoCloseable {

    private val logger = LoggerFactory.getLogger(HikariStorageService::class.java)
    private val main: HikariDataSource = build()
    private val database: Database = Database.connect(main)
    private val keyValue: ExposedKeyValueStore

    private val dialect: Dialect = dialectOf(config.driver)
    private val pluginDataSources: ConcurrentHashMap<String, DataSource> = ConcurrentHashMap()
    private val warnedNonIsolating: AtomicBoolean = AtomicBoolean(false)

    init {
        logger.info(
            "初始化数据库连接池: driver={} url={} dialect={}",
            config.driver, config.url, dialect,
        )
        // DDL 由 Exposed 维护
        transaction(database) {
            SchemaUtils.create(KvTable)
        }
        keyValue = ExposedKeyValueStore(database)
    }

    /**
     * 跑 Flyway 框架基线 migration（V1 留空 baseline；未来加 V2/V3 ALTER 时生效）。
     * 由 BootstrapMain 在 init 阶段显式调用。
     */
    public fun migrate() {
        Flyway.configure(this.javaClass.classLoader)
            .dataSource(main)
            .locations("classpath:db/migration/xkbot")
            .baselineOnMigrate(true)
            .load()
            .migrate()
    }

    override fun dataSource(): DataSource = main

    override fun database(): Database = database

    override fun pluginDataSource(pluginId: String): DataSource {
        val safe = sanitizeSchemaName(pluginId)
        return if (dialect.supportsSchemaIsolation) {
            pluginDataSources.computeIfAbsent(safe) {
                ensureSchema(safe)
                val resetSchema = if (dialect == Dialect.H2) "PUBLIC" else "public"
                SchemaScopedDataSource(main, schemaName = safe, resetSchema = resetSchema)
            }
        } else {
            if (warnedNonIsolating.compareAndSet(false, true)) {
                logger.warn(
                    "driver={} 不支持 schema 隔离；插件共享主数据源；" +
                        "插件作者请通过表名前缀（如 'xkbot_<pluginId>_*'）规避冲突",
                    config.driver,
                )
            }
            main
        }
    }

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
            // 不设 idleTimeout / minimumIdle: HikariCP 默认 minimumIdle=maximumPoolSize（固定池），
            // 对 Bot 场景连接数少（默认 10）固定池最合理，避免频繁创建/销毁连接。
            poolName = "xkbot-main"
            driverClassName = driverClassFor(config.driver)
        }
        return HikariDataSource(cfg)
    }

    private fun ensureSchema(schemaName: String) {
        main.connection.use { conn ->
            conn.createStatement().use { stmt ->
                stmt.executeUpdate("CREATE SCHEMA IF NOT EXISTS \"$schemaName\"")
            }
        }
    }

    private fun driverClassFor(driver: String): String = when (driver.lowercase()) {
        "h2" -> "org.h2.Driver"
        "sqlite" -> "org.sqlite.JDBC"
        "mysql" -> "com.mysql.cj.jdbc.Driver"
        "postgresql", "postgres" -> "org.postgresql.Driver"
        else -> error("未支持的数据库 driver: $driver")
    }

    /**
     * 把插件 id 清洗为合法的 schema 名: 仅保留 `[a-zA-Z0-9_]`，长度上限 32。
     * 防止 LP / 插件 id 形如 `my-plugin` 在 SQL 里被解析成减号引发语法错误。
     */
    private fun sanitizeSchemaName(pluginId: String): String {
        val cleaned = pluginId.replace(Regex("[^A-Za-z0-9_]"), "_")
        return if (cleaned.length > 32) cleaned.substring(0, 32) else cleaned
    }
}

/**
 * 基于 Exposed 1.0 jdbc 的 [KeyValueStore] 实现。
 *
 * 所有方法走 `withContext(Dispatchers.IO) { suspendTransaction(database) { ... } }`，
 * 保证 suspend 调用方不阻塞调用线程；upsert 由 Exposed 翻译为各 dialect 对应语法
 * （H2 MERGE / MySQL ON DUP KEY / PG ON CONFLICT / SQLite ON CONFLICT）。
 */
internal class ExposedKeyValueStore(private val database: Database) : KeyValueStore {

    override suspend fun get(key: String): ByteArray? = withContext(Dispatchers.IO) {
        suspendTransaction(database) {
            KvTable.select(KvTable.value)
                .where { KvTable.key eq key }
                .singleOrNull()
                ?.get(KvTable.value)
        }
    }

    override suspend fun put(key: String, value: ByteArray): Unit = withContext(Dispatchers.IO) {
        suspendTransaction(database) {
            // 不显式指定 conflict keys: Exposed 自动按 PK 解析（KvTable.key 已是 PK）。
            // 显式传 keys 会让 H2 MODE=MYSQL / 真实 MySQL dialect 抛
            // UnsupportedByDialectException（MySQL ON DUP KEY 不支持显式 keys）。
            KvTable.upsert {
                it[KvTable.key] = key
                it[KvTable.value] = value
                it[KvTable.updatedAtMillis] = System.currentTimeMillis()
            }
        }
    }

    override suspend fun remove(key: String): Boolean = withContext(Dispatchers.IO) {
        suspendTransaction(database) {
            KvTable.deleteWhere { KvTable.key eq key } > 0
        }
    }

    override suspend fun list(prefix: String): List<String> = withContext(Dispatchers.IO) {
        suspendTransaction(database) {
            KvTable.select(KvTable.key)
                .where { KvTable.key like "$prefix%" }
                .orderBy(KvTable.key)
                .map { it[KvTable.key] }
        }
    }
}
