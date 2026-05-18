package top.zoyn.xkbot.storage

import org.jetbrains.exposed.v1.core.Table

/**
 * XkBot 框架 KV 存储表。
 *
 * - `k` VARCHAR(255) 主键
 * - `v` VARBINARY 值（最大 64KB；Exposed `binary` 列在 H2/MySQL/PG 都映射到合适的字节流类型）
 * - `updated_at` 存毫秒时间戳（避免依赖 Exposed `exposed-kotlin-datetime` 子模块）
 *
 * DDL 由 [HikariStorageService] 启动时通过 Exposed `SchemaUtils.create` 维护。
 * Flyway 仅用于跨版本 ALTER 演进。
 */
internal object KvTable : Table("xkbot_kv") {
    val key = varchar("k", 255)
    val value = binary("v", 65535)
    val updatedAtMillis = long("updated_at")

    override val primaryKey: PrimaryKey = PrimaryKey(key)
}
