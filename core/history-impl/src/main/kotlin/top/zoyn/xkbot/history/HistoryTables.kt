package top.zoyn.xkbot.history

import org.jetbrains.exposed.v1.core.Table

/**
 * 历史消息表。
 *
 * DDL 由本模块自己的 Flyway location 维护（`db/migration/history/h2`），不在这里建表，
 * 也不使用运行时补列那套（见规划修订 R1 §16.4）。
 */
internal object HistoryMessagesTable : Table("xkbot_history_messages") {
    val recordId = long("record_id").autoIncrement()
    val platform = varchar("platform", 32)
    val botId = long("bot_id")
    val conversationType = varchar("conversation_type", 16)
    val conversationId = varchar("conversation_id", 128)
    val messageId = varchar("message_id", 190).nullable()
    val senderId = long("sender_id")
    val senderName = varchar("sender_name", 190).nullable()
    val sentAt = long("sent_at").nullable()
    val receivedAt = long("received_at")
    val effectiveAt = long("effective_at")
    val timeSource = varchar("time_source", 16)
    val direction = varchar("direction", 16)
    val textContent = text("text_content")
    val segmentsJson = text("segments_json")
    val segmentsVersion = integer("segments_version")
    val replyToMessageId = varchar("reply_to_message_id", 190).nullable()
    val recalledAt = long("recalled_at").nullable()

    override val primaryKey: PrimaryKey = PrimaryKey(recordId)
}

/** 会话采集状态与修订版本。 */
internal object HistoryScopesTable : Table("xkbot_history_scopes") {
    val platform = varchar("platform", 32)
    val botId = long("bot_id")
    val conversationType = varchar("conversation_type", 16)
    val conversationId = varchar("conversation_id", 128)
    /** 会话启用状态；列名避开 SQL 关键字，避免 Exposed 加引号与 DDL 大小写不一致。 */
    val state = varchar("scope_state", 16)
    val retentionDays = integer("retention_days").nullable()
    val revision = long("revision")
    val collectingSince = long("collecting_since").nullable()
    val updatedAt = long("updated_at")

    override val primaryKey: PrimaryKey = PrimaryKey(platform, botId, conversationType, conversationId)
}

/** 已知缺口（队列溢出、写入失败、崩溃）。 */
internal object HistoryGapsTable : Table("xkbot_history_gaps") {
    val gapId = long("gap_id").autoIncrement()
    val platform = varchar("platform", 32)
    val botId = long("bot_id")
    val conversationType = varchar("conversation_type", 16)
    val conversationId = varchar("conversation_id", 128)
    val kind = varchar("kind", 32)
    val detail = varchar("detail", 500).nullable()
    val fromAt = long("from_at")
    val toAt = long("to_at")
    val createdAt = long("created_at")

    override val primaryKey: PrimaryKey = PrimaryKey(gapId)
}
