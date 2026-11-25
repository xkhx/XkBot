package top.zoyn.xkbot.permission.xkperm

import org.jetbrains.exposed.v1.core.Table

/**
 * xkperm 的三张表。
 *
 * DDL 由 Exposed `SchemaUtils.create` 维护（与框架其它模块一致）。
 * **以后任何列变更都必须走独立 Flyway 脚本**（`SchemaUtils.create` 只建不改）。
 */
internal object XkPermGroupTable : Table("xkperm_group") {
    val name = varchar("name", 64)
    val displayName = varchar("display_name", 64)
    val weight = integer("weight").default(0)
    val builtin = bool("builtin").default(false)
    val createdAt = long("created_at")

    override val primaryKey: PrimaryKey = PrimaryKey(name)
}

internal object XkPermNodeTable : Table("xkperm_node") {
    /** `USER` / `GROUP`。 */
    val holderType = varchar("holder_type", 8)

    /** QQ 号字符串或组名。 */
    val holderId = varchar("holder_id", 64)

    /** `0` = 全局，否则为群号。 */
    val scope = long("scope").default(0)
    val node = varchar("node", 255)
    val value = bool("value")
    val expiresAt = long("expires_at").nullable()
    val createdAt = long("created_at")
    val createdBy = long("created_by").nullable()

    override val primaryKey: PrimaryKey = PrimaryKey(holderType, holderId, scope, node)
}

internal object XkPermParentTable : Table("xkperm_parent") {
    val holderType = varchar("holder_type", 8)
    val holderId = varchar("holder_id", 64)
    val scope = long("scope").default(0)
    val parent = varchar("parent", 64)
    val expiresAt = long("expires_at").nullable()
    val createdAt = long("created_at")
    val createdBy = long("created_by").nullable()

    override val primaryKey: PrimaryKey = PrimaryKey(holderType, holderId, scope, parent)
}

/** 持有者类型在库里的字符串表示。 */
internal object HolderTypeCode {
    const val USER: String = "USER"
    const val GROUP: String = "GROUP"
}
