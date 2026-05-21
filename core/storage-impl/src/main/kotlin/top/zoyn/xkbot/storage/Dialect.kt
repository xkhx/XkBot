package top.zoyn.xkbot.storage

/**
 * 数据库 dialect 枚举。仅用于 storage-impl 内部分支选择
 * （schema 隔离、特殊语法 fallback 等）。
 */
internal enum class Dialect {
    H2, MYSQL, POSTGRESQL, SQLITE, OTHER;

    /**
     * 当前 dialect 是否支持 schema 级别的命名空间隔离。
     * - H2: 原生 `CREATE SCHEMA IF NOT EXISTS`
     * - PostgreSQL: 原生 `CREATE SCHEMA IF NOT EXISTS`
     * - MySQL: schema = database，建库代价更大且需要单独权限，本轮不走 schema 路径
     * - SQLite: 单文件库，无 schema 概念
     */
    val supportsSchemaIsolation: Boolean get() = this == H2 || this == POSTGRESQL
}

internal fun dialectOf(driver: String): Dialect = when (driver.lowercase()) {
    "h2" -> Dialect.H2
    "mysql" -> Dialect.MYSQL
    "postgresql", "postgres" -> Dialect.POSTGRESQL
    "sqlite" -> Dialect.SQLITE
    else -> Dialect.OTHER
}
