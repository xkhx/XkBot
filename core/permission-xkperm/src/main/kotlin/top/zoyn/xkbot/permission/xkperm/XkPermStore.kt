package top.zoyn.xkbot.permission.xkperm

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.jdbc.update
import top.zoyn.xkbot.api.permission.PermissionGroup
import javax.sql.DataSource

/**
 * xkperm 的存储层：建表、种子化内置组、加载快照、所有写操作。
 *
 * 约定：所有方法都是一次独立事务（`suspendTransaction` + `Dispatchers.IO`），
 * 「设置」用同事务内 delete + insert，避免依赖方言的 upsert。
 */
internal class XkPermStore(private val dataSource: DataSource) {

    private val database: Database = Database.connect(dataSource)

    private suspend fun <T> io(block: () -> T): T =
        withContext(Dispatchers.IO) { suspendTransaction(database) { block() } }

    /** 建表 + 种子化内置组（幂等）。 */
    suspend fun init(now: Long) = io {
        SchemaUtils.create(XkPermGroupTable, XkPermNodeTable, XkPermParentTable)
        seedBuiltinGroups(now)
    }

    private fun seedBuiltinGroups(now: Long) {
        for (name in BUILTIN_GROUPS) {
            val existing = XkPermGroupTable.selectAll()
                .where { XkPermGroupTable.name eq name }
                .firstOrNull()
            if (existing == null) {
                XkPermGroupTable.insert {
                    it[XkPermGroupTable.name] = name
                    it[displayName] = DEFAULT_DISPLAY_NAMES[name] ?: name
                    it[weight] = 0
                    it[builtin] = true
                    it[createdAt] = now
                }
            } else if (!existing[XkPermGroupTable.builtin]) {
                // 老库/手工数据里的同名组补上 builtin 标记
                XkPermGroupTable.update({ XkPermGroupTable.name eq name }) {
                    it[builtin] = true
                }
            }
        }
    }

    /** 全量加载快照（千行级，简单可靠）。 */
    suspend fun load(now: Long): Snapshot = io {
        val groups = XkPermGroupTable.selectAll().associate {
            it[XkPermGroupTable.name] to PermissionGroup(
                name = it[XkPermGroupTable.name],
                displayName = it[XkPermGroupTable.displayName],
                weight = it[XkPermGroupTable.weight],
                builtin = it[XkPermGroupTable.builtin],
            )
        }

        val userNodes = LinkedHashMap<Long, MutableList<NodeRow>>()
        val groupNodes = LinkedHashMap<String, MutableList<NodeRow>>()
        var nextExpiry: Long? = null

        for (row in XkPermNodeTable.selectAll()) {
            val expiresAt = row[XkPermNodeTable.expiresAt]
            if (expiresAt != null) {
                if (expiresAt <= now) continue
                nextExpiry = minOf(nextExpiry ?: Long.MAX_VALUE, expiresAt)
            }
            val node = NodeRow(
                node = row[XkPermNodeTable.node],
                value = row[XkPermNodeTable.value],
                scope = row[XkPermNodeTable.scope],
                expiresAt = expiresAt,
            )
            when (row[XkPermNodeTable.holderType]) {
                HolderTypeCode.USER -> {
                    val qq = row[XkPermNodeTable.holderId].toLongOrNull() ?: continue
                    userNodes.getOrPut(qq) { mutableListOf() } += node
                }
                HolderTypeCode.GROUP -> groupNodes
                    .getOrPut(row[XkPermNodeTable.holderId]) { mutableListOf() } += node
            }
        }

        val userParents = LinkedHashMap<Long, MutableList<ParentRow>>()
        val groupParents = LinkedHashMap<String, MutableList<ParentRow>>()
        for (row in XkPermParentTable.selectAll()) {
            val expiresAt = row[XkPermParentTable.expiresAt]
            if (expiresAt != null) {
                if (expiresAt <= now) continue
                nextExpiry = minOf(nextExpiry ?: Long.MAX_VALUE, expiresAt)
            }
            val parent = ParentRow(
                group = row[XkPermParentTable.parent],
                scope = row[XkPermParentTable.scope],
                expiresAt = expiresAt,
            )
            when (row[XkPermParentTable.holderType]) {
                HolderTypeCode.USER -> {
                    val qq = row[XkPermParentTable.holderId].toLongOrNull() ?: continue
                    userParents.getOrPut(qq) { mutableListOf() } += parent
                }
                HolderTypeCode.GROUP -> groupParents
                    .getOrPut(row[XkPermParentTable.holderId]) { mutableListOf() } += parent
            }
        }

        Snapshot(
            groups = groups,
            userNodes = userNodes.mapValues { it.value.toList() },
            groupNodes = groupNodes.mapValues { it.value.toList() },
            userParents = userParents.mapValues { it.value.toList() },
            groupParents = groupParents.mapValues { it.value.toList() },
            nextExpiryAt = nextExpiry,
        )
    }

    // ------------------------------------------------------------------
    // 节点
    // ------------------------------------------------------------------

    suspend fun setNode(
        holderType: String,
        holderId: String,
        scope: Long,
        node: String,
        value: Boolean,
        expiresAt: Long?,
        now: Long,
        operator: Long?,
    ) = io {
        XkPermNodeTable.deleteWhere {
            (XkPermNodeTable.holderType eq holderType) and
                (XkPermNodeTable.holderId eq holderId) and
                (XkPermNodeTable.scope eq scope) and
                (XkPermNodeTable.node eq node)
        }
        XkPermNodeTable.insert {
            it[XkPermNodeTable.holderType] = holderType
            it[XkPermNodeTable.holderId] = holderId
            it[XkPermNodeTable.scope] = scope
            it[XkPermNodeTable.node] = node
            it[XkPermNodeTable.value] = value
            it[XkPermNodeTable.expiresAt] = expiresAt
            it[createdAt] = now
            it[createdBy] = operator
        }
    }

    suspend fun unsetNode(holderType: String, holderId: String, scope: Long, node: String): Boolean = io {
        XkPermNodeTable.deleteWhere {
            (XkPermNodeTable.holderType eq holderType) and
                (XkPermNodeTable.holderId eq holderId) and
                (XkPermNodeTable.scope eq scope) and
                (XkPermNodeTable.node eq node)
        } > 0
    }

    // ------------------------------------------------------------------
    // 继承
    // ------------------------------------------------------------------

    suspend fun addParent(
        holderType: String,
        holderId: String,
        group: String,
        scope: Long,
        expiresAt: Long?,
        now: Long,
        operator: Long?,
    ) = io {
        XkPermParentTable.deleteWhere {
            (XkPermParentTable.holderType eq holderType) and
                (XkPermParentTable.holderId eq holderId) and
                (XkPermParentTable.scope eq scope) and
                (XkPermParentTable.parent eq group)
        }
        XkPermParentTable.insert {
            it[XkPermParentTable.holderType] = holderType
            it[XkPermParentTable.holderId] = holderId
            it[XkPermParentTable.scope] = scope
            it[XkPermParentTable.parent] = group
            it[XkPermParentTable.expiresAt] = expiresAt
            it[createdAt] = now
            it[createdBy] = operator
        }
    }

    suspend fun removeParent(holderType: String, holderId: String, group: String, scope: Long): Boolean = io {
        XkPermParentTable.deleteWhere {
            (XkPermParentTable.holderType eq holderType) and
                (XkPermParentTable.holderId eq holderId) and
                (XkPermParentTable.scope eq scope) and
                (XkPermParentTable.parent eq group)
        } > 0
    }

    // ------------------------------------------------------------------
    // 组
    // ------------------------------------------------------------------

    suspend fun createGroup(name: String, displayName: String, weight: Int, now: Long) = io {
        XkPermGroupTable.insert {
            it[XkPermGroupTable.name] = name
            it[XkPermGroupTable.displayName] = displayName
            it[XkPermGroupTable.weight] = weight
            it[builtin] = false
            it[createdAt] = now
        }
    }

    suspend fun updateGroup(name: String, displayName: String?, weight: Int?): Boolean = io {
        val existing = XkPermGroupTable.selectAll().where { XkPermGroupTable.name eq name }.firstOrNull()
            ?: return@io false
        XkPermGroupTable.update({ XkPermGroupTable.name eq name }) {
            it[XkPermGroupTable.displayName] = displayName ?: existing[XkPermGroupTable.displayName]
            it[XkPermGroupTable.weight] = weight ?: existing[XkPermGroupTable.weight]
        }
        true
    }

    /** 删组时连带清理：该组节点、该组作为持有者的继承、所有以它为父组的关系。 */
    suspend fun deleteGroup(name: String): Boolean = io {
        XkPermGroupTable.deleteWhere { XkPermGroupTable.name eq name } > 0
        XkPermNodeTable.deleteWhere {
            (XkPermNodeTable.holderType eq HolderTypeCode.GROUP) and (XkPermNodeTable.holderId eq name)
        }
        XkPermParentTable.deleteWhere {
            (XkPermParentTable.holderType eq HolderTypeCode.GROUP) and (XkPermParentTable.holderId eq name)
        }
        XkPermParentTable.deleteWhere { XkPermParentTable.parent eq name }
        true
    }

    // ------------------------------------------------------------------
    // 过期清理
    // ------------------------------------------------------------------

    /** 删除已过期的节点与继承行，返回删除条数。 */
    suspend fun deleteExpired(now: Long): Int = io {
        val nodes = XkPermNodeTable.deleteWhere {
            XkPermNodeTable.expiresAt.isNotNull() and (XkPermNodeTable.expiresAt lessEq now)
        }
        val parents = XkPermParentTable.deleteWhere {
            XkPermParentTable.expiresAt.isNotNull() and (XkPermParentTable.expiresAt lessEq now)
        }
        nodes + parents
    }

    /** 是否还有未过期的时间点（供 janitor 判断是否值得重建快照）。 */
    suspend fun hasLiveRows(now: Long): Boolean = io {
        XkPermNodeTable.selectAll()
            .where { XkPermNodeTable.expiresAt.isNotNull() and (XkPermNodeTable.expiresAt greater now) }
            .limit(1)
            .any() ||
            XkPermParentTable.selectAll()
                .where { XkPermParentTable.expiresAt.isNotNull() and (XkPermParentTable.expiresAt greater now) }
                .limit(1)
                .any()
    }

    internal companion object {
        val BUILTIN_GROUPS: List<String> = listOf(
            Resolver.BUILTIN_DEFAULT,
            Resolver.BUILTIN_MEMBER,
            Resolver.BUILTIN_ADMIN,
            Resolver.BUILTIN_OWNER,
        )

        val DEFAULT_DISPLAY_NAMES: Map<String, String> = mapOf(
            Resolver.BUILTIN_DEFAULT to "默认",
            Resolver.BUILTIN_MEMBER to "群成员",
            Resolver.BUILTIN_ADMIN to "群管理员",
            Resolver.BUILTIN_OWNER to "群主",
        )
    }
}
