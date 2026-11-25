package top.zoyn.xkbot.history

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.SendResultStatus
import top.zoyn.xkbot.api.bot.SentMessage
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.GroupMessageRecallEvent
import top.zoyn.xkbot.api.history.ConversationKey
import top.zoyn.xkbot.api.history.ConversationType
import top.zoyn.xkbot.api.history.MessageDirection
import top.zoyn.xkbot.api.history.TimeSource
import top.zoyn.xkbot.api.message.MessageSegment

/**
 * 把框架事件与发送结果标准化后写入队列。
 *
 * 时间策略（规划 §7.1）：首版无法证明 `GroupMessageEvent.timestamp` 一定是平台发送时间，
 * 因此 `sentAt` 一律留空，用本地接收时间并标记 [TimeSource.LOCAL_RECEIVE]，不编造源时间。
 */
public class HistoryRecorder internal constructor(
    private val settings: HistorySettings,
    private val worker: HistoryWriteWorker,
    private val repository: HistoryRepository,
    private val scopeEnabled: suspend (ConversationKey) -> Boolean,
) {
    private val logger = LoggerFactory.getLogger(HistoryRecorder::class.java)

    /** 入站群消息。 */
    public suspend fun onGroupMessage(event: GroupMessageEvent) {
        if (!settings.enabled) return
        val scope = scopeOf(event.bot.platform, event.bot.id, event.groupId)
        if (!scopeEnabled(scope)) return
        val now = System.currentTimeMillis()
        val row = HistoryRepository.Row(
            scope = scope,
            messageId = event.messageId,
            senderId = event.senderId,
            senderName = event.senderNickname,
            text = event.message.contentToString(),
            message = event.message,
            sentAt = null,
            receivedAt = now,
            effectiveAt = now,
            timeSource = TimeSource.LOCAL_RECEIVE,
            direction = MessageDirection.INBOUND,
            replyToMessageId = event.message.segments.filterIsInstance<MessageSegment.Reply>().firstOrNull()?.messageId,
        )
        if (!worker.enqueue(row)) {
            repository.addGap(scope, "QUEUE_FULL", "入站消息写入队列已满", now)
        }
    }

    /**
     * 群消息撤回。
     *
     * 与采集开关**解耦**：即使该会话已停止采集，只要库里已有这条记录，仍要打上撤回标记。
     * 撤回只打标记、正文保留（部署方选择：撤回不等于删除）。
     */
    public suspend fun onGroupRecall(event: GroupMessageRecallEvent) {
        if (!settings.enabled) return
        val scope = scopeOf(event.bot.platform, event.bot.id, event.groupId)
        runCatching { repository.recall(scope, event.messageId, System.currentTimeMillis()) }
            .onFailure { logger.warn("处理撤回失败：{}", it.message) }
    }

    /** 出站消息（只接受上游明确确认成功的）。 */
    public suspend fun onSent(sent: SentMessage) {
        if (!settings.enabled || !settings.recordOutgoing) return
        if (sent.status != SendResultStatus.CONFIRMED) {
            // 失败/未知（超时、网络中断）只用于诊断：既不能当成功记下来，也不该静默消失，
            // 因此打一条 INFO，让真机验收与运维能确认框架确实收到了这个结果。
            logger.info(
                "出站消息未确认，不写入历史：status={} action={} {}:{} messageId={}",
                sent.status, sent.action, sent.conversationType, sent.conversationId, sent.messageId,
            )
            return
        }
        if (sent.conversationType != "group") return
        val now = sent.confirmedAt.takeIf { it > 0 } ?: System.currentTimeMillis()
        val scope = scopeOf(sent.platform, sent.botId, sent.conversationId)
        if (!scopeEnabled(scope)) return
        val row = HistoryRepository.Row(
            scope = scope,
            messageId = sent.messageId,
            senderId = sent.botId,
            senderName = null,
            text = sent.message.contentToString(),
            message = sent.message,
            sentAt = null,
            receivedAt = now,
            effectiveAt = now,
            timeSource = TimeSource.LOCAL_RECEIVE,
            direction = MessageDirection.OUTBOUND,
            replyToMessageId = sent.message.segments.filterIsInstance<MessageSegment.Reply>().firstOrNull()?.messageId,
        )
        if (!worker.enqueue(row)) {
            repository.addGap(scope, "QUEUE_FULL", "出站消息写入队列已满", now)
        }
    }

    private fun scopeOf(platform: String, botId: Long, conversationId: Any): ConversationKey =
        ConversationKey(
            platform = platform,
            botId = botId,
            type = ConversationType.GROUP,
            conversationId = conversationId.toString(),
        )
}
