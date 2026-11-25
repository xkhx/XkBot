package top.zoyn.xkbot.history

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.countDistinct
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.like
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.suspendTransaction
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.history.ConversationKey
import top.zoyn.xkbot.api.history.HistoryMessage
import top.zoyn.xkbot.api.history.MessageDirection
import top.zoyn.xkbot.api.history.TimeSource
import top.zoyn.xkbot.api.message.Message

/**
 * 历史数据仓库：所有 SQL 都集中在这里。
 *
 * 只由单个写入协程与查询服务调用；复用框架数据源，不管理也不关闭连接池。
 * 表结构由本模块的 Flyway location 维护（见 `db/migration/history/h2/V1__history.sql`）。
 */
internal class HistoryRepository(
    private val database: Database,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) {
    private val logger = LoggerFactory.getLogger(HistoryRepository::class.java)

    // ------------------------------------------------------------------
    // 作用域条件（三张表各一份，避免串表）
    // ------------------------------------------------------------------

    private fun messagesScope(scope: ConversationKey): Op<Boolean> =
        (HistoryMessagesTable.platform eq scope.platform) and
            (HistoryMessagesTable.botId eq scope.botId) and
            (HistoryMessagesTable.conversationType eq scope.type.name) and
            (HistoryMessagesTable.conversationId eq scope.conversationId)

    private fun scopesScope(scope: ConversationKey): Op<Boolean> =
        (HistoryScopesTable.platform eq scope.platform) and
            (HistoryScopesTable.botId eq scope.botId) and
            (HistoryScopesTable.conversationType eq scope.type.name) and
            (HistoryScopesTable.conversationId eq scope.conversationId)

    private fun gapsScope(scope: ConversationKey): Op<Boolean> =
        (HistoryGapsTable.platform eq scope.platform) and
            (HistoryGapsTable.botId eq scope.botId) and
            (HistoryGapsTable.conversationType eq scope.type.name) and
            (HistoryGapsTable.conversationId eq scope.conversationId)

    // ------------------------------------------------------------------
    // 会话状态
    // ------------------------------------------------------------------

    suspend fun scopeState(scope: ConversationKey): ScopeState? = io {
        HistoryScopesTable.selectAll().where { scopesScope(scope) }.firstOrNull()?.let { row ->
            ScopeState(
                state = row[HistoryScopesTable.state],
                revision = row[HistoryScopesTable.revision],
                collectingSince = row[HistoryScopesTable.collectingSince],
                retentionDays = row[HistoryScopesTable.retentionDays],
            )
        }
    }

    suspend fun setScopeState(scope: ConversationKey, enabled: Boolean, retentionDays: Int?, now: Long) = io {
        val existing = HistoryScopesTable.selectAll().where { scopesScope(scope) }.firstOrNull()
        val state = if (enabled) STATE_ENABLED else STATE_DISABLED
        if (existing == null) {
            HistoryScopesTable.insert {
                it[platform] = scope.platform
                it[botId] = scope.botId
                it[conversationType] = scope.type.name
                it[conversationId] = scope.conversationId
                it[HistoryScopesTable.state] = state
                it[HistoryScopesTable.retentionDays] = retentionDays
                it[revision] = 1L
                it[collectingSince] = if (enabled) now else null
                it[updatedAt] = now
            }
        } else {
            HistoryScopesTable.update({ scopesScope(scope) }) {
                it[HistoryScopesTable.state] = state
                if (retentionDays != null) it[HistoryScopesTable.retentionDays] = retentionDays
                it[revision] = existing[HistoryScopesTable.revision] + 1
                it[collectingSince] = if (enabled) {
                    existing[HistoryScopesTable.collectingSince] ?: now
                } else {
                    null
                }
                it[updatedAt] = now
            }
        }
    }

    suspend fun collectingScopes(): List<ConversationKey> = io {
        HistoryScopesTable.selectAll()
            .where { HistoryScopesTable.state eq STATE_ENABLED }
            .map { row ->
                ConversationKey(
                    platform = row[HistoryScopesTable.platform],
                    botId = row[HistoryScopesTable.botId],
                    type = ConversationTypeCodec.parse(row[HistoryScopesTable.conversationType]),
                    conversationId = row[HistoryScopesTable.conversationId],
                )
            }
    }

    /**
     * 快照上界：取该会话最新一条记录（按自增 [HistoryMessagesTable.recordId] 倒序）的时间与序号。
     *
     * 刻意不用 `MAX()` 聚合：聚合结果行与 Exposed 的结果映射容易在方言/模式下取到 null，
     * 一旦退化成 (0,0) 就会把整页查询过滤成空。这里用主键倒序取一行，语义等价且更稳。
     */
    suspend fun snapshotBounds(scope: ConversationKey): Pair<Long, Long> = io {
        val row = HistoryMessagesTable
            .select(HistoryMessagesTable.effectiveAt, HistoryMessagesTable.recordId)
            .where { messagesScope(scope) }
            .orderBy(HistoryMessagesTable.recordId to SortOrder.DESC)
            .limit(1)
            .firstOrNull()
            ?: return@io 0L to 0L
        row[HistoryMessagesTable.effectiveAt] to row[HistoryMessagesTable.recordId]
    }

    // ------------------------------------------------------------------
    // 写入
    // ------------------------------------------------------------------

    internal data class Row(
        val scope: ConversationKey,
        val messageId: String?,
        val senderId: Long,
        val senderName: String?,
        val text: String,
        val message: Message,
        val sentAt: Long?,
        val receivedAt: Long,
        val effectiveAt: Long,
        val timeSource: TimeSource,
        val direction: MessageDirection,
        val replyToMessageId: String?,
    )

    /**
     * 批量写入，返回 `(写入数, 去重数)`。
     *
     * 去重按**批内聚合**处理：每个作用域一条 `message_id IN (...)` 查询即可，
     * 不再逐行 `SELECT`（旧实现一批 200 行要 400 次往返）；插入走 JDBC batch。
     * `message_id` 为 NULL 的行不参与去重（语义不变）。
     */
    suspend fun insertBatch(rows: List<Row>): Pair<Int, Int> = io {
        if (rows.isEmpty()) return@io 0 to 0
        var duplicates = 0
        val toInsert = ArrayList<Row>(rows.size)
        val seen = HashSet<Pair<ConversationKey, String>>()
        for ((scope, group) in rows.groupBy { it.scope }) {
            val ids = group.mapNotNull { it.messageId }.distinct()
            val existing: Set<String> = if (ids.isEmpty()) {
                emptySet()
            } else {
                HistoryMessagesTable.select(HistoryMessagesTable.messageId)
                    .where { messagesScope(scope) and (HistoryMessagesTable.messageId inList ids) }
                    .mapNotNullTo(HashSet()) { it[HistoryMessagesTable.messageId] }
            }
            for (row in group) {
                val id = row.messageId
                if (id != null && (id in existing || !seen.add(scope to id))) {
                    duplicates++
                    continue
                }
                toInsert += row
            }
        }
        if (toInsert.isNotEmpty()) {
            HistoryMessagesTable.batchInsert(toInsert) { row ->
                this[HistoryMessagesTable.platform] = row.scope.platform
                this[HistoryMessagesTable.botId] = row.scope.botId
                this[HistoryMessagesTable.conversationType] = row.scope.type.name
                this[HistoryMessagesTable.conversationId] = row.scope.conversationId
                this[HistoryMessagesTable.messageId] = row.messageId
                this[HistoryMessagesTable.senderId] = row.senderId
                this[HistoryMessagesTable.senderName] = row.senderName
                this[HistoryMessagesTable.sentAt] = row.sentAt
                this[HistoryMessagesTable.receivedAt] = row.receivedAt
                this[HistoryMessagesTable.effectiveAt] = row.effectiveAt
                this[HistoryMessagesTable.timeSource] = row.timeSource.name
                this[HistoryMessagesTable.direction] = row.direction.name
                this[HistoryMessagesTable.textContent] = row.text
                this[HistoryMessagesTable.segmentsJson] = json.encodeToString(Message.serializer(), row.message)
                this[HistoryMessagesTable.segmentsVersion] = SEGMENTS_VERSION
                this[HistoryMessagesTable.replyToMessageId] = row.replyToMessageId
                this[HistoryMessagesTable.recalledAt] = null
            }
        }
        toInsert.size to duplicates
    }

    suspend fun addGap(scope: ConversationKey, kind: String, detail: String?, at: Long) = io {
        runCatching {
            HistoryGapsTable.insert {
                it[platform] = scope.platform
                it[botId] = scope.botId
                it[conversationType] = scope.type.name
                it[conversationId] = scope.conversationId
                it[HistoryGapsTable.kind] = kind
                it[HistoryGapsTable.detail] = detail?.take(500)
                it[fromAt] = at
                it[toAt] = at
                it[createdAt] = at
            }
        }.onFailure { logger.warn("记录历史缺口失败：{}", it.message) }
        Unit
    }

    suspend fun gapCount(scope: ConversationKey): Int = io {
        HistoryGapsTable.selectAll().where { gapsScope(scope) }.count().toInt()
    }

    // ------------------------------------------------------------------
    // 查询
    // ------------------------------------------------------------------

    internal data class PageQuery(
        val scope: ConversationKey,
        val upperEffectiveAt: Long,
        val upperRecordId: Long,
        val fromInclusive: Long? = null,
        val toExclusive: Long? = null,
        val senderId: Long? = null,
        val direction: MessageDirection? = null,
        val keyword: String? = null,
        val ascending: Boolean = true,
        val afterEffectiveAt: Long? = null,
        val afterRecordId: Long? = null,
        val limit: Int = 100,
    )

    private fun PageQuery.filterCondition(includeSnapshot: Boolean): Op<Boolean> {
        var condition = messagesScope(scope)
        if (includeSnapshot) {
            // 上界是「快照时刻已落库」的闭区间：两个边界都取 lessEq，
            // 两个维度同向递增，因此 AND 组合既不会漏行也不会把新行算进旧快照。
            condition = condition and
                (HistoryMessagesTable.effectiveAt lessEq upperEffectiveAt) and
                (HistoryMessagesTable.recordId lessEq upperRecordId)
        }
        fromInclusive?.let { condition = condition and (HistoryMessagesTable.effectiveAt greaterEq it) }
        toExclusive?.let { condition = condition and (HistoryMessagesTable.effectiveAt less it) }
        senderId?.let { condition = condition and (HistoryMessagesTable.senderId eq it) }
        direction?.let { condition = condition and (HistoryMessagesTable.direction eq it.name) }
        keyword?.let { keywordValue ->
            val escaped = keywordValue.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            condition = condition and (HistoryMessagesTable.textContent like "%$escaped%")
        }
        if (afterEffectiveAt != null && afterRecordId != null) {
            condition = if (ascending) {
                condition and (
                    (HistoryMessagesTable.effectiveAt greater afterEffectiveAt) or
                        ((HistoryMessagesTable.effectiveAt eq afterEffectiveAt) and
                            (HistoryMessagesTable.recordId greater afterRecordId))
                    )
            } else {
                condition and (
                    (HistoryMessagesTable.effectiveAt less afterEffectiveAt) or
                        ((HistoryMessagesTable.effectiveAt eq afterEffectiveAt) and
                            (HistoryMessagesTable.recordId less afterRecordId))
                    )
            }
        }
        return condition
    }

    suspend fun page(query: PageQuery): List<HistoryMessage> = io {
        val order = if (query.ascending) SortOrder.ASC else SortOrder.DESC
        HistoryMessagesTable.selectAll()
            .where { query.filterCondition(includeSnapshot = true) }
            .orderBy(HistoryMessagesTable.effectiveAt to order, HistoryMessagesTable.recordId to order)
            .limit(query.limit)
            .map { it.toHistoryMessage(query.scope) }
    }

    /** 条数与参与者数：一条 SQL 同时取 `COUNT(*)` 与 `COUNT(DISTINCT sender_id)`，避免两次扫表。 */
    suspend fun countAndParticipants(query: PageQuery): Pair<Long, Long> = io {
        val condition = query.filterCondition(includeSnapshot = false)
        val total = HistoryMessagesTable.recordId.count()
        val participants = HistoryMessagesTable.senderId.countDistinct()
        val row = HistoryMessagesTable.select(total, participants).where { condition }.first()
        row[total] to row[participants]
    }

    suspend fun findByMessageId(scope: ConversationKey, messageId: String): HistoryMessage? = io {
        HistoryMessagesTable.selectAll()
            .where { messagesScope(scope) and (HistoryMessagesTable.messageId eq messageId) }
            .firstOrNull()
            ?.toHistoryMessage(scope)
    }

    suspend fun findByRecordId(scope: ConversationKey, recordId: Long): HistoryMessage? = io {
        HistoryMessagesTable.selectAll()
            .where { messagesScope(scope) and (HistoryMessagesTable.recordId eq recordId) }
            .firstOrNull()
            ?.toHistoryMessage(scope)
    }

    suspend fun totalRows(): Long = io { HistoryMessagesTable.selectAll().count() }

    // ------------------------------------------------------------------
    // 撤回与清理
    // ------------------------------------------------------------------

    /**
     * 标记撤回。
     *
     * 按部署方要求：**只打 `recalledAt` 标记，正文与消息段保留**，因此撤回过的消息仍可被查询读出。
     * 若将来需要"撤回即清正文"，这里是唯一改动点（同时要改 [HistoryMessage] 的文档与验收用例）。
     */
    suspend fun recall(scope: ConversationKey, messageId: String, now: Long): Boolean = io {
        val updated = HistoryMessagesTable.update({
            messagesScope(scope) and (HistoryMessagesTable.messageId eq messageId)
        }) {
            it[recalledAt] = now
        }
        if (updated > 0) bumpRevision(scope, now)
        updated > 0
    }

    /** 删除早于截止点的记录（单次最多 [limit] 条）。返回删除数量。 */
    suspend fun deleteBefore(scope: ConversationKey?, cutoff: Long, limit: Int, now: Long): Int = io {
        val base = HistoryMessagesTable.effectiveAt less cutoff
        val condition = if (scope == null) base else base and messagesScope(scope)
        val ids = HistoryMessagesTable.select(HistoryMessagesTable.recordId)
            .where { condition }
            .limit(limit)
            .map { it[HistoryMessagesTable.recordId] }
        if (ids.isEmpty()) return@io 0
        HistoryMessagesTable.deleteWhere { HistoryMessagesTable.recordId inList ids }
        if (scope != null) bumpRevision(scope, now)
        ids.size
    }

    /** 删除最旧的 [limit] 条记录（按自增序号升序，跨会话）。返回删除数量。 */
    suspend fun deleteOldest(limit: Int): Int = io {
        val ids = HistoryMessagesTable.select(HistoryMessagesTable.recordId)
            .orderBy(HistoryMessagesTable.recordId to SortOrder.ASC)
            .limit(limit)
            .map { it[HistoryMessagesTable.recordId] }
        if (ids.isEmpty()) return@io 0
        HistoryMessagesTable.deleteWhere { HistoryMessagesTable.recordId inList ids }
        ids.size
    }

    /** 清理已撤回且超过墓碑保留期的记录。 */
    suspend fun reapTombstones(cutoff: Long, limit: Int): Int = io {
        val ids = HistoryMessagesTable.select(HistoryMessagesTable.recordId)
            .where {
                HistoryMessagesTable.recalledAt.isNotNull() and (HistoryMessagesTable.recalledAt less cutoff)
            }
            .limit(limit)
            .map { it[HistoryMessagesTable.recordId] }
        if (ids.isEmpty()) return@io 0
        HistoryMessagesTable.deleteWhere { HistoryMessagesTable.recordId inList ids }
        ids.size
    }

    private fun bumpRevision(scope: ConversationKey, now: Long) {
        val row = HistoryScopesTable.selectAll().where { scopesScope(scope) }.firstOrNull() ?: return
        HistoryScopesTable.update({ scopesScope(scope) }) {
            it[revision] = row[HistoryScopesTable.revision] + 1
            it[updatedAt] = now
        }
    }

    // ------------------------------------------------------------------
    // 映射
    // ------------------------------------------------------------------

    private fun ResultRow.toHistoryMessage(scope: ConversationKey): HistoryMessage {
        val segments = runCatching {
            json.decodeFromString(Message.serializer(), this[HistoryMessagesTable.segmentsJson])
        }.getOrDefault(Message.EMPTY)
        return HistoryMessage(
            recordId = this[HistoryMessagesTable.recordId],
            scope = scope,
            messageId = this[HistoryMessagesTable.messageId],
            senderId = this[HistoryMessagesTable.senderId],
            senderName = this[HistoryMessagesTable.senderName],
            text = this[HistoryMessagesTable.textContent],
            message = segments,
            sentAt = this[HistoryMessagesTable.sentAt],
            receivedAt = this[HistoryMessagesTable.receivedAt],
            effectiveAt = this[HistoryMessagesTable.effectiveAt],
            timeSource = runCatching { TimeSource.valueOf(this[HistoryMessagesTable.timeSource]) }
                .getOrDefault(TimeSource.LOCAL_RECEIVE),
            direction = runCatching { MessageDirection.valueOf(this[HistoryMessagesTable.direction]) }
                .getOrDefault(MessageDirection.INBOUND),
            recalledAt = this[HistoryMessagesTable.recalledAt],
            replyToMessageId = this[HistoryMessagesTable.replyToMessageId],
        )
    }

    private suspend fun <T> io(block: suspend () -> T): T =
        withContext(Dispatchers.IO) { suspendTransaction(database) { block() } }

    internal data class ScopeState(
        val state: String,
        val revision: Long,
        val collectingSince: Long?,
        val retentionDays: Int?,
    ) {
        val enabled: Boolean get() = state == STATE_ENABLED
    }

    internal companion object {
        const val STATE_ENABLED: String = "ENABLED"
        const val STATE_DISABLED: String = "DISABLED"
        const val SEGMENTS_VERSION: Int = 1
    }
}

/** 会话类型与库内字符串的互转，集中一处避免到处写 `valueOf`。 */
internal object ConversationTypeCodec {
    fun parse(raw: String): top.zoyn.xkbot.api.history.ConversationType =
        runCatching { top.zoyn.xkbot.api.history.ConversationType.valueOf(raw) }
            .getOrDefault(top.zoyn.xkbot.api.history.ConversationType.GROUP)
}
