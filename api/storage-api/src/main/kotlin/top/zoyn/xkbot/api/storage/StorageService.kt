package top.zoyn.xkbot.api.storage

import org.jetbrains.exposed.v1.jdbc.Database
import javax.sql.DataSource

/**
 * 框架统一存储服务。
 *
 * - [dataSource]: 框架默认数据源（HikariCP + 默认 H2 file）。
 * - [pluginDataSource]: 每个插件独立的数据源（首版可与默认共享，仅按 schema 隔离）。
 * - [database]: Exposed [Database] 实例，插件可直接用 `transaction(database()) { ... }` 做 ORM 操作。
 * - [kv]: 基于默认数据源的简单 KV 存储。
 */
public interface StorageService {

    public fun dataSource(): DataSource

    public fun pluginDataSource(pluginId: String): DataSource

    /**
     * Exposed [Database] 实例（连接到框架默认数据源）。
     *
     * 插件用法: 
     * ```kotlin
     * import org.jetbrains.exposed.v1.core.*
     * import org.jetbrains.exposed.v1.jdbc.transactions.transaction
     *
     * transaction(context.storage.database()) {
     *     SchemaUtils.create(MyTable)
     *     MyTable.insert { it[name] = "test" }
     * }
     * ```
     */
    public fun database(): Database

    public fun kv(): KeyValueStore
}

/** 简单 Key-Value 存储；底层默认是 H2 单表实现。 */
public interface KeyValueStore {

    public suspend fun get(key: String): ByteArray?

    public suspend fun put(key: String, value: ByteArray)

    public suspend fun remove(key: String): Boolean

    public suspend fun list(prefix: String): List<String>
}

/** 插件可声明自己的 Flyway migration 目录。 */
public interface MigrationSource {
    public fun classpathLocation(): String
}
