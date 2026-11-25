package top.zoyn.xkbot.history

import top.zoyn.xkbot.api.history.ChatHistoryService
import top.zoyn.xkbot.api.history.CoverageKind
import top.zoyn.xkbot.api.history.HistoryCoverage
import top.zoyn.xkbot.api.history.HistoryException
import top.zoyn.xkbot.api.history.HistoryMessage
import top.zoyn.xkbot.api.history.HistoryOrder
import top.zoyn.xkbot.api.history.HistoryPage
import top.zoyn.xkbot.api.history.HistoryQuery
import top.zoyn.xkbot.api.history.HistorySnapshot
import top.zoyn.xkbot.api.history.HistoryState
import top.zoyn.xkbot.api.history.HistoryStats
import top.zoyn.xkbot.api.history.HistoryStatus
import top.zoyn.xkbot.api.history.MessageDirection
import top.zoyn.xkbot.api.history.MessageKey
import java.util.Base64

/**
 * 只读查询服务实现。
 *
 * 语义要点：
 * - 服务故障抛 [HistoryException.Unavailable]，不用"空列表"冒充
 * - `get()` 只有确实没有该记录（或已清理/已撤回正文）才返回 null
 * - 快照创建前先等提交屏障，超时即明确报错
 */
internal class DefaultChatHistoryService(
    private val repository: HistoryRepository,
    private val worker: HistoryWriteWorker,
    private val settings: HistorySettings,
    private val coverageProvider: suspend (top.zoyn.xkbot.api.history.ConversationKey) -> CoverageKind,
    private val clock: () -> Long = System::currentTimeMillis,
) : ChatHistoryService {

    override suspend fun status(scope: top.zoyn.xkbot.api.history.ConversationKey): HistoryStatus {
        if (!settings.enabled) {
            return HistoryStatus(HistoryState.DISABLED, enabled = false, collecting = false, readable = false)
        }
        val state = runCatching { repository.scopeState(scope) }.getOrElse {
            return HistoryStatus(
                state = HistoryState.DEGRADED,
                enabled = true,
                collecting = false,
                readable = false,
                message = "读取会话状态失败：${it.message}",
            )
        }
        val workerStats = worker.stats()
        val degraded = workerStats.failed > 0 || workerStats.dropped > 0
        return HistoryStatus(
            state = if (degraded) HistoryState.DEGRADED else HistoryState.AVAILABLE,
            enabled = true,
            collecting = state?.enabled == true,
            readable = true,
            message = if (degraded) {
                "存在写入失败 ${workerStats.failed} 条、队列丢弃 ${workerStats.dropped} 条"
            } else {
                ""
            },
        )
    }

    override suspend fun snapshot(scope: top.zoyn.xkbot.api.history.ConversationKey): HistorySnapshot {
        if (!settings.enabled) throw HistoryException.Disabled()
        // 提交屏障：等待调用前已接收的数据落库，而不是 sleep
        if (!worker.awaitCommit(settings.snapshotTimeoutMillis)) {
            throw HistoryException.Unavailable("等待写入提交超时（${settings.snapshotTimeoutMillis}ms），历史数据暂不可一致读取")
        }
        val (effective, record) = try {
            repository.snapshotBounds(scope)
        } catch (t: Throwable) {
            throw HistoryException.Unavailable("读取快照上界失败：${t.message}", t)
        }
        val state = repository.scopeState(scope)
        return HistorySnapshot(
            scope = scope,
            upperEffectiveAt = effective,
            upperRecordId = record,
            revision = state?.revision ?: 0L,
            createdAt = clock(),
        )
    }

    override suspend fun query(query: HistoryQuery): HistoryPage {
        if (!settings.enabled) throw HistoryException.Disabled()
        val limit = query.limit
        if (limit !in 1..minOf(settings.maxPageSize, ChatHistoryService.MAX_PAGE_SIZE)) {
            throw HistoryException.InvalidQuery("limit 需在 1..${minOf(settings.maxPageSize, ChatHistoryService.MAX_PAGE_SIZE)}，当前 $limit")
        }
        requireKeywordWindow(query)
        val snapshot = query.snapshot ?: snapshot(query.scope)
        if (snapshot.scope != query.scope) {
            throw HistoryException.InvalidQuery("快照与本查询的会话不一致")
        }
        val cursor = query.cursor?.let { decodeCursor(it, query.scope) }
        val pageQuery = HistoryRepository.PageQuery(
            scope = query.scope,
            upperEffectiveAt = snapshot.upperEffectiveAt,
            upperRecordId = snapshot.upperRecordId,
            fromInclusive = query.fromInclusive,
            toExclusive = query.toExclusive,
            senderId = query.senderId,
            direction = query.direction,
            keyword = query.keyword?.takeIf { it.isNotBlank() },
            ascending = query.order == HistoryOrder.ASC,
            afterEffectiveAt = cursor?.effectiveAt,
            afterRecordId = cursor?.recordId,
            limit = limit,
        )
        val items = try {
            repository.page(pageQuery)
        } catch (t: Throwable) {
            throw HistoryException.Unavailable("查询历史失败：${t.message}", t)
        }
        val nextCursor = if (items.size == limit) {
            val last = items.last()
            encodeCursor(snapshot, last.effectiveAt, last.recordId, clock())
        } else {
            null
        }
        return HistoryPage(
            items = items,
            nextCursor = nextCursor,
            snapshot = snapshot,
            coverage = coverage(query.scope, snapshot),
        )
    }

    override suspend fun get(key: MessageKey): HistoryMessage? {
        if (!settings.enabled) throw HistoryException.Disabled()
        return try {
            repository.findByMessageId(key.scope, key.messageId)
        } catch (t: Throwable) {
            throw HistoryException.Unavailable("读取消息失败：${t.message}", t)
        }
    }

    override suspend fun context(key: MessageKey, before: Int, after: Int): HistoryPage {
        if (!settings.enabled) throw HistoryException.Disabled()
        if (before !in 0..ChatHistoryService.MAX_CONTEXT || after !in 0..ChatHistoryService.MAX_CONTEXT) {
            throw HistoryException.InvalidQuery("before / after 需在 0..${ChatHistoryService.MAX_CONTEXT}")
        }
        val target = repository.findByMessageId(key.scope, key.messageId)
            ?: throw HistoryException.InvalidQuery("目标消息不存在或已被清理：${key.messageId}")
        val snapshot = snapshot(key.scope)
        val beforePage = if (before > 0) {
            repository.page(
                HistoryRepository.PageQuery(
                    scope = key.scope,
                    upperEffectiveAt = snapshot.upperEffectiveAt,
                    upperRecordId = snapshot.upperRecordId,
                    ascending = false,
                    afterEffectiveAt = target.effectiveAt,
                    afterRecordId = target.recordId,
                    limit = before,
                ),
            ).reversed()
        } else {
            emptyList()
        }
        val afterPage = if (after > 0) {
            repository.page(
                HistoryRepository.PageQuery(
                    scope = key.scope,
                    upperEffectiveAt = snapshot.upperEffectiveAt,
                    upperRecordId = snapshot.upperRecordId,
                    ascending = true,
                    afterEffectiveAt = target.effectiveAt,
                    afterRecordId = target.recordId,
                    limit = after,
                ),
            )
        } else {
            emptyList()
        }
        return HistoryPage(
            items = beforePage + listOf(target) + afterPage,
            nextCursor = null,
            snapshot = snapshot,
            coverage = coverage(key.scope, snapshot),
        )
    }

    override suspend fun statistics(query: HistoryQuery): HistoryStats {
        if (!settings.enabled) throw HistoryException.Disabled()
        if (query.cursor != null) {
            throw HistoryException.InvalidQuery("statistics 不接受分页游标")
        }
        requireKeywordWindow(query)
        // 与 query() 一致：统计也要等提交屏障，否则会给出比列表更旧的计数
        if (!worker.awaitCommit(settings.snapshotTimeoutMillis)) {
            throw HistoryException.Unavailable("等待写入提交超时（${settings.snapshotTimeoutMillis}ms），历史统计暂不可一致读取")
        }
        val pageQuery = HistoryRepository.PageQuery(
            scope = query.scope,
            upperEffectiveAt = Long.MAX_VALUE,
            upperRecordId = Long.MAX_VALUE,
            fromInclusive = query.fromInclusive,
            toExclusive = query.toExclusive,
            senderId = query.senderId,
            direction = query.direction,
            keyword = query.keyword?.takeIf { it.isNotBlank() },
            limit = 1,
        )
        val (count, participants) = try {
            repository.countAndParticipants(pageQuery)
        } catch (t: Throwable) {
            throw HistoryException.Unavailable("统计历史失败：${t.message}", t)
        }
        return HistoryStats(
            count = count,
            participantCount = participants,
            fromInclusive = query.fromInclusive,
            toExclusive = query.toExclusive,
        )
    }

    /**
     * 覆盖范围缓存：`collectingSince` / `gapCount` / `kind` 在一次翻页里几乎不变，
     * 但旧实现每页都查两次库（scopeState + gapCount）。这里用短 TTL 缓存，
     * `note`（含快照上界）仍然每页现算，保证诊断信息新鲜。
     */
    private data class CoverageCore(
        val kind: CoverageKind,
        val collectingSince: Long?,
        val gapCount: Int,
        val expiresAt: Long,
    )

    private val coverageCache = java.util.concurrent.ConcurrentHashMap<
        top.zoyn.xkbot.api.history.ConversationKey,
        CoverageCore,
        >()

    /**
     * 关键词检索必须显式限定时间窗。
     *
     * `text` 是 CLOB，`LIKE '%…%'` 无法走索引；不设窗口就等于允许扫整库。
     * 这里宁可报错要求调用方收窄范围，也不静默做全表扫描。
     */
    private fun requireKeywordWindow(query: HistoryQuery) {
        if (query.keyword.isNullOrBlank()) return
        val from = query.fromInclusive ?: throw HistoryException.InvalidQuery(
            "关键词检索必须指定 fromInclusive（text 是 CLOB、无法走索引，需限定时间窗）",
        )
        val to = query.toExclusive ?: clock()
        val window = to - from
        val maxWindow = settings.keywordMaxLookbackDays * DAY_MILLIS
        if (window > maxWindow) {
            throw HistoryException.InvalidQuery(
                "关键词检索时间窗 ${window / DAY_MILLIS} 天超过上限 ${settings.keywordMaxLookbackDays} 天" +
                    "（history.keyword-max-lookback-days）",
            )
        }
    }

    private suspend fun coverage(
        scope: top.zoyn.xkbot.api.history.ConversationKey,
        snapshot: HistorySnapshot,
    ): HistoryCoverage {
        val now = clock()
        val cached = coverageCache[scope]
        val core = if (cached != null && cached.expiresAt > now) {
            cached
        } else {
            val state = runCatching { repository.scopeState(scope) }.getOrNull()
            val gaps = runCatching { repository.gapCount(scope) }.getOrDefault(0)
            CoverageCore(
                kind = coverageProvider(scope),
                collectingSince = state?.collectingSince,
                gapCount = gaps,
                expiresAt = now + COVERAGE_TTL_MS,
            ).also { coverageCache[scope] = it }
        }
        return HistoryCoverage(
            kind = core.kind,
            collectingSince = core.collectingSince,
            gapCount = core.gapCount,
            note = "快照上界 effectiveAt=${snapshot.upperEffectiveAt} recordId=${snapshot.upperRecordId}",
        )
    }

    // ------------------------------------------------------------------
    // 游标：不透明、绑定快照与会话、带有效期
    // ------------------------------------------------------------------

    private data class Cursor(val effectiveAt: Long, val recordId: Long)

    private fun encodeCursor(snapshot: HistorySnapshot, effectiveAt: Long, recordId: Long, now: Long): String {
        val raw = "v1|${snapshot.scope.platform}|${snapshot.scope.botId}|${snapshot.scope.conversationId}|" +
            "$effectiveAt|$recordId|${snapshot.revision}|$now"
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.toByteArray(Charsets.UTF_8))
    }

    private fun decodeCursor(cursor: String, scope: top.zoyn.xkbot.api.history.ConversationKey): Cursor {
        val raw = runCatching {
            String(Base64.getUrlDecoder().decode(cursor), Charsets.UTF_8)
        }.getOrNull() ?: throw HistoryException.InvalidQuery("游标格式非法")

        val parts = raw.split('|')
        if (parts.size != 8 || parts[0] != "v1") throw HistoryException.InvalidQuery("游标格式非法")
        if (parts[1] != scope.platform || parts[2] != scope.botId.toString() || parts[3] != scope.conversationId) {
            throw HistoryException.InvalidQuery("游标与本次查询的会话不一致")
        }
        val effectiveAt = parts[4].toLongOrNull() ?: throw HistoryException.InvalidQuery("游标格式非法")
        val recordId = parts[5].toLongOrNull() ?: throw HistoryException.InvalidQuery("游标格式非法")
        val createdAt = parts[7].toLongOrNull() ?: throw HistoryException.InvalidQuery("游标格式非法")
        if (clock() - createdAt > settings.cursorTtlMillis) {
            throw HistoryException.SnapshotExpired("游标已过期，请重新查询")
        }
        return Cursor(effectiveAt, recordId)
    }

    private companion object {
        /** 覆盖范围缓存 TTL：翻页期间复用，避免每页两次额外查询。 */
        const val COVERAGE_TTL_MS: Long = 2_000L
        const val DAY_MILLIS: Long = 24L * 60 * 60 * 1000
    }
}

/** 全局关闭时注入的禁用实现：状态可查，其余明确报禁用。 */
internal class DisabledChatHistoryService(
    private val reason: String = "聊天记录功能未启用",
) : ChatHistoryService {
    override suspend fun status(scope: top.zoyn.xkbot.api.history.ConversationKey): HistoryStatus =
        HistoryStatus(HistoryState.DISABLED, enabled = false, collecting = false, readable = false, message = reason)

    override suspend fun snapshot(scope: top.zoyn.xkbot.api.history.ConversationKey): HistorySnapshot =
        throw HistoryException.Disabled(reason)

    override suspend fun query(query: HistoryQuery): HistoryPage =
        throw HistoryException.Disabled(reason)

    override suspend fun get(key: MessageKey): HistoryMessage? =
        throw HistoryException.Disabled(reason)

    override suspend fun context(key: MessageKey, before: Int, after: Int): HistoryPage =
        throw HistoryException.Disabled(reason)

    override suspend fun statistics(query: HistoryQuery): HistoryStats =
        throw HistoryException.Disabled(reason)
}
