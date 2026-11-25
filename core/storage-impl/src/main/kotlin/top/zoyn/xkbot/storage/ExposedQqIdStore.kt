package top.zoyn.xkbot.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.max
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import top.zoyn.xkbot.api.qqbot.QqIdKind
import top.zoyn.xkbot.api.qqbot.QqIdRecord
import top.zoyn.xkbot.api.qqbot.QqIdStore
import top.zoyn.xkbot.api.qqbot.QqPlatform
import javax.sql.DataSource

/**
 * QQ 官方 Bot 的 openid → 数字 ID 映射表。
 *
 * ID 分区：用户从 [QqPlatform.USER_ID_BASE]、群从 [QqPlatform.GROUP_ID_BASE] 起各自递增，
 * 与真实 QQ 号 / 群号不重叠，且都在 2^53 以内（前端 JSON 不丢精度）。
 *
 * DDL 由 [ExposedQqIdStore] 构造时通过 Exposed `SchemaUtils.create` 维护，与框架 KV 表一致。
 */
internal object QqIdMapTable : Table("qqbot_id_map") {
    val appId = varchar("app_id", 64)
    val kind = varchar("kind", 16)
    val openId = varchar("open_id", 128)
    val mappedId = long("mapped_id")
    val unionOpenId = varchar("union_open_id", 128).nullable()
    val nickname = varchar("nickname", 256).nullable()
    val firstSeen = long("first_seen")
    val lastSeen = long("last_seen")

    override val primaryKey: PrimaryKey = PrimaryKey(appId, kind, openId)
}

/**
 * 基于 Exposed 的 [QqIdStore] 实现。
 *
 * 分配策略：取该 `(appId, kind)` 下当前 `mapped_id` 最大值 + 1（无记录时取分区基数），
 * 在进程内互斥 + 唯一索引双重保护，重启后不会重复分配；同一 openid 永远得到同一数字 ID。
 */
public class ExposedQqIdStore private constructor(
    private val database: Database,
) : QqIdStore {

    private val allocateMutex: Mutex = Mutex()

    override suspend fun get(appId: String, kind: QqIdKind, openId: String): QqIdRecord? =
        withContext(Dispatchers.IO) {
            suspendTransaction(database) {
                QqIdMapTable.selectAll()
                    .where {
                        (QqIdMapTable.appId eq appId) and
                            (QqIdMapTable.kind eq kind.name) and
                            (QqIdMapTable.openId eq openId)
                    }
                    .firstOrNull()
                    ?.toRecord()
            }
        }

    override suspend fun getByMappedId(appId: String, kind: QqIdKind, mappedId: Long): QqIdRecord? =
        withContext(Dispatchers.IO) {
            suspendTransaction(database) {
                QqIdMapTable.selectAll()
                    .where {
                        (QqIdMapTable.appId eq appId) and
                            (QqIdMapTable.kind eq kind.name) and
                            (QqIdMapTable.mappedId eq mappedId)
                    }
                    .firstOrNull()
                    ?.toRecord()
            }
        }

    override suspend fun upsert(
        appId: String,
        kind: QqIdKind,
        openId: String,
        unionOpenId: String?,
        nickname: String?,
    ): QqIdRecord {
        val now = System.currentTimeMillis()
        return allocateMutex.withLock {
            withContext(Dispatchers.IO) {
                suspendTransaction(database) {
                    val existing = QqIdMapTable.selectAll()
                        .where {
                            (QqIdMapTable.appId eq appId) and
                                (QqIdMapTable.kind eq kind.name) and
                                (QqIdMapTable.openId eq openId)
                        }
                        .firstOrNull()

                    if (existing != null) {
                        QqIdMapTable.update({
                            (QqIdMapTable.appId eq appId) and
                                (QqIdMapTable.kind eq kind.name) and
                                (QqIdMapTable.openId eq openId)
                        }) {
                            if (!unionOpenId.isNullOrEmpty()) it[QqIdMapTable.unionOpenId] = unionOpenId
                            if (!nickname.isNullOrEmpty()) it[QqIdMapTable.nickname] = nickname
                            it[QqIdMapTable.lastSeen] = now
                        }
                        return@suspendTransaction existing.toRecord().copy(
                            unionOpenId = unionOpenId?.takeIf { it.isNotEmpty() } ?: existing[QqIdMapTable.unionOpenId],
                            nickname = nickname?.takeIf { it.isNotEmpty() } ?: existing[QqIdMapTable.nickname],
                            lastSeen = now,
                        )
                    }

                    val base = when (kind) {
                        QqIdKind.USER -> QqPlatform.USER_ID_BASE
                        QqIdKind.GROUP -> QqPlatform.GROUP_ID_BASE
                    }
                    val next = allocate(appId, kind, base)
                    QqIdMapTable.insert {
                        it[QqIdMapTable.appId] = appId
                        it[QqIdMapTable.kind] = kind.name
                        it[QqIdMapTable.openId] = openId
                        it[mappedId] = next
                        it[QqIdMapTable.unionOpenId] = unionOpenId
                        it[QqIdMapTable.nickname] = nickname
                        it[firstSeen] = now
                        it[QqIdMapTable.lastSeen] = now
                    }
                    QqIdRecord(
                        appId = appId,
                        kind = kind,
                        openId = openId,
                        mappedId = next,
                        unionOpenId = unionOpenId,
                        nickname = nickname,
                        firstSeen = now,
                        lastSeen = now,
                    )
                }
            }
        }
    }

    override suspend fun list(appId: String, kind: QqIdKind, limit: Int): List<QqIdRecord> =
        withContext(Dispatchers.IO) {
            suspendTransaction(database) {
                QqIdMapTable.selectAll()
                    .where { (QqIdMapTable.appId eq appId) and (QqIdMapTable.kind eq kind.name) }
                    .orderBy(QqIdMapTable.lastSeen to SortOrder.DESC)
                    .limit(limit)
                    .map { it.toRecord() }
            }
        }

    private fun allocate(appId: String, kind: QqIdKind, base: Long): Long {
        val maxColumn = QqIdMapTable.mappedId.max()
        val maxId = QqIdMapTable.select(maxColumn)
            .where { (QqIdMapTable.appId eq appId) and (QqIdMapTable.kind eq kind.name) }
            .firstOrNull()
            ?.getOrNull(maxColumn)
        return if (maxId == null) base else maxId + 1
    }

    private fun ResultRow.toRecord(): QqIdRecord = QqIdRecord(
        appId = this[QqIdMapTable.appId],
        kind = runCatching { QqIdKind.valueOf(this[QqIdMapTable.kind]) }.getOrDefault(QqIdKind.USER),
        openId = this[QqIdMapTable.openId],
        mappedId = this[QqIdMapTable.mappedId],
        unionOpenId = this[QqIdMapTable.unionOpenId],
        nickname = this[QqIdMapTable.nickname],
        firstSeen = this[QqIdMapTable.firstSeen],
        lastSeen = this[QqIdMapTable.lastSeen],
    )

    public companion object {
        /** 连接既有数据源并确保映射表存在。 */
        public fun create(dataSource: DataSource): ExposedQqIdStore {
            val database = Database.connect(dataSource)
            // SchemaUtils 必须在事务内执行（与 HikariStorageService 建 KvTable 的写法一致），
            // 否则 Exposed 会抛 "No transaction in context"
            transaction(database) {
                SchemaUtils.create(QqIdMapTable)
            }
            return ExposedQqIdStore(database)
        }

        /** 直接使用既有 Exposed [Database]（表已存在时无需再建）。 */
        public fun attach(database: Database): ExposedQqIdStore = ExposedQqIdStore(database)
    }
}
