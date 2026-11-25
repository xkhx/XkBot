package top.zoyn.xkbot.api.history

import top.zoyn.xkbot.api.message.Message

/**
 * 一条历史消息。
 *
 * [recordId] 是框架内部序号，用于稳定排序与游标；[messageId] 是平台消息 ID，可能缺失。
 * 撤回只打 [recalledAt] 标记，**正文与消息段保留**（本框架默认策略：撤回不等于删除，
 * 是否对外展示由消费插件按 `recalled` 自行决定）。
 */
public data class HistoryMessage(
    public val recordId: Long,
    public val scope: ConversationKey,
    public val messageId: String?,
    public val senderId: Long,
    public val senderName: String?,
    /** 纯文本内容，供关键词检索与展示。 */
    public val text: String,
    /** 结构化消息段；与 [text] 同源。 */
    public val message: Message,
    /** 平台发送时间；缺失时为 null。 */
    public val sentAt: Long?,
    /** 框架收到或确认的时间。 */
    public val receivedAt: Long,
    /** 排序与过滤使用的时间：`sentAt ?: receivedAt`。 */
    public val effectiveAt: Long,
    public val timeSource: TimeSource,
    public val direction: MessageDirection,
    public val recalledAt: Long? = null,
    public val replyToMessageId: String? = null,
) {
    /** 是否已被撤回。 */
    public val recalled: Boolean get() = recalledAt != null
}

/** 查询排序。 */
public enum class HistoryOrder {
    /** 时间升序（默认），适合顺序阅读。 */
    ASC,

    /** 时间降序，适合"最近 N 条"。 */
    DESC,
}

/**
 * 查询条件。
 *
 * [scope] 必填：服务端不接受"省略作用域即全库查询"。
 * [snapshot] 缺省时由服务为本次查询创建快照，后续翻页应复用返回的同一个快照。
 */
public data class HistoryQuery(
    public val scope: ConversationKey,
    public val snapshot: HistorySnapshot? = null,
    /** 包含下界（epoch 毫秒）。 */
    public val fromInclusive: Long? = null,
    /** 排除上界（epoch 毫秒）。 */
    public val toExclusive: Long? = null,
    public val senderId: Long? = null,
    public val direction: MessageDirection? = null,
    /** 字面量包含匹配；不接受 SQL 片段或正则。 */
    /**
     * 字面量包含匹配；不接受 SQL 片段或正则。
     *
     * **必须同时给出 [fromInclusive]**（且窗口不超过 `history.keyword-max-lookback-days`，默认 30 天）：
     * 正文是 CLOB，`LIKE '%…%'` 无法走索引，不设窗口等于允许扫整库，因此违规会抛
     * [HistoryException.InvalidQuery]。
     */
    public val keyword: String? = null,
    public val order: HistoryOrder = HistoryOrder.ASC,
    /** 1..[ChatHistoryService.MAX_PAGE_SIZE]。 */
    public val limit: Int = 100,
    /** 不透明分页游标；与快照、过滤条件绑定。 */
    public val cursor: String? = null,
)

/**
 * 查询快照：限定本次分页的时间上界与会话修订版本。
 *
 * @property upperEffectiveAt 快照包含的最大 `effectiveAt`
 * @property upperRecordId 同一毫秒内的最大 `recordId`
 * @property revision 会话修订版本；撤回、清理、修正都会推进它
 */
public data class HistorySnapshot(
    public val scope: ConversationKey,
    public val upperEffectiveAt: Long,
    public val upperRecordId: Long,
    public val revision: Long,
    public val createdAt: Long,
)

/** 一页查询结果。 */
public data class HistoryPage(
    public val items: List<HistoryMessage>,
    public val nextCursor: String?,
    public val snapshot: HistorySnapshot,
    public val coverage: HistoryCoverage,
)

/** 采集覆盖范围的准确描述。 */
public enum class CoverageKind {
    /** 协议保证该会话的全部群消息都可见（OneBot 普通群消息）。 */
    FULL,

    /** 只能看到 @机器人 的消息（官方 Bot 未开全量模式）。 */
    MENTION_ONLY,

    /** 只能看到与机器人发生过交互的消息，无法断言完整性。 */
    OBSERVED_ONLY,

    /** 无法判断。 */
    UNKNOWN,
}

/**
 * 覆盖范围。
 *
 * @property kind 可见性等级
 * @property collectingSince 该会话开始采集的时间；未启用为 null
 * @property gapCount 已知缺口数量（队列溢出、写入失败等）
 * @property note 人类可读的补充说明
 */
public data class HistoryCoverage(
    public val kind: CoverageKind = CoverageKind.UNKNOWN,
    public val collectingSince: Long? = null,
    public val gapCount: Int = 0,
    public val note: String = "",
)

/** 服务状态。 */
public enum class HistoryState {
    DISABLED,
    AVAILABLE,
    DEGRADED,
}

/**
 * 服务与单个会话的状态。
 *
 * @property enabled 全局记录功能是否开启
 * @property collecting 该会话当前是否在采集
 * @property readable 是否允许读取该会话历史（关闭采集不影响读取）
 */
public data class HistoryStatus(
    public val state: HistoryState,
    public val enabled: Boolean,
    public val collecting: Boolean,
    public val readable: Boolean,
    public val message: String = "",
)

/** 统计结果。 */
public data class HistoryStats(
    public val count: Long,
    public val participantCount: Long,
    public val fromInclusive: Long? = null,
    public val toExclusive: Long? = null,
)
