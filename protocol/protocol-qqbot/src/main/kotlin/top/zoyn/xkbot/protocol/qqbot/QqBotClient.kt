package top.zoyn.xkbot.protocol.qqbot

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotActionException
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.BotLoginInfo
import top.zoyn.xkbot.api.bot.BotRuntimeStatus
import top.zoyn.xkbot.api.bot.ForwardNode
import top.zoyn.xkbot.api.bot.GroupInfo
import top.zoyn.xkbot.api.bot.GroupMemberInfo
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.qqbot.QqIdKind
import top.zoyn.xkbot.api.qqbot.QqInteractionSupport
import top.zoyn.xkbot.api.qqbot.QqMuteOperationType
import kotlin.coroutines.coroutineContext

/**
 * QQ 官方 Bot 的 [BotClient] 实现。
 *
 * 官方与 OneBot 最大的差异是**被动回复**：发消息必须带上触发消息的 `msg_id`（或 `event_id`），
 * 且有时间与次数上限（群 5 分钟 5 次、单聊 60 分钟 4 次）。插件只调用 `event.reply()`，
 * 因此这里按以下顺序自动定位回复目标：
 *
 * 1. 协程上下文里的 [QqReplyContext]（分发器发布事件时放入，覆盖监听器与命令执行内的回复）
 * 2. 该目标最近一条入站消息（覆盖插件自己 `launch` 导致上下文丢失的情况）
 * 3. 该目标待处理的事件 ID（加群、加好友、互动等事件的首次回复）
 * 4. 主动消息（仅在配置 [QqBotProfile.allowActiveMessage] 时）
 *
 * 都不满足时抛 [BotActionException]，并给出可执行的中文提示。
 */
public class QqBotClient(
    private val profile: QqBotProfile,
    private val api: QqOpenApi,
    private val mapper: QqIdMapper,
    private val logger: Logger = LoggerFactory.getLogger(QqBotClient::class.java),
    /** 框架级富字段发送观察者（聊天历史）；null 不记录。 */
    private val messageObserver: top.zoyn.xkbot.api.bot.MessageSendObserver? = null,
) : BotClient, QqInteractionSupport {

    private val appId: String = profile.appId
    private val botId: Long = profile.botId

    /** 聊天流水日志，与 OneBot 共用 `Chat` logger。 */
    private val chatLogger = LoggerFactory.getLogger("Chat")

    /** 目标 → 最近入站消息。 */
    private val recentInbound: LinkedHashMap<String, RecentInbound> = LinkedHashMap()

    /** 目标 → 待消费的事件 ID。 */
    private val pendingEvents: LinkedHashMap<String, String> = LinkedHashMap()

    /** `msg_id` → 已使用的 `msg_seq`。 */
    private val seqCounters: LinkedHashMap<String, Int> = LinkedHashMap()

    /** 消息 ID → 发送目标，供 [deleteMessage] 使用。 */
    private val messageTargets: LinkedHashMap<String, QqReplyTarget> = LinkedHashMap()

    /** 群 openid → 已知群信息（避免反复查询白名单接口）。 */
    private val groupInfoCache: LinkedHashMap<String, GroupInfo> = LinkedHashMap()

    @Volatile
    private var connected: Boolean = false

    @Volatile
    private var lastHeartbeatAtMs: Long = 0L

    @Volatile
    private var selfNickname: String = profile.name

    /** 群管理服务复用的 OpenAPI 入口。 */
    internal fun openApi(): QqOpenApi = api

    // ------------------------------------------------------------------
    // 连接状态（由适配器 / 网关维护）
    // ------------------------------------------------------------------

    /** 网关握手成功后调用。 */
    public fun markConnected(nickname: String? = null) {
        connected = true
        if (!nickname.isNullOrEmpty()) selfNickname = nickname
        touch()
    }

    /** 连接断开时调用。 */
    public fun markDisconnected() {
        connected = false
    }

    /** 收到心跳或任意事件时调用。 */
    public fun touch() {
        lastHeartbeatAtMs = System.currentTimeMillis()
    }

    /** 当前是否在线。 */
    public val isConnected: Boolean get() = connected

    /** 最近一次心跳时间。 */
    public val lastHeartbeatAt: Long get() = lastHeartbeatAtMs

    /**
     * 记录一条入站消息，作为后续被动回复的候选目标。
     *
     * @param eventId 事件 ID（加群、加好友等），用于事件类事件的首次回复
     */
    public fun recordInbound(target: QqReplyTarget, msgId: String, receivedAt: Long, eventId: String? = null) {
        synchronized(recentInbound) {
            recentInbound[targetKey(target)] = RecentInbound(msgId, receivedAt)
            trim(recentInbound, MAX_TRACKED_TARGETS)
            if (eventId != null) {
                pendingEvents[targetKey(target)] = eventId
                trim(pendingEvents, MAX_TRACKED_TARGETS)
            }
        }
        rememberMessage(msgId, target)
    }

    /** 记录消息所属目标，供撤回使用。 */
    public fun rememberMessage(messageId: String, target: QqReplyTarget) {
        synchronized(messageTargets) {
            messageTargets[messageId] = target
            trim(messageTargets, MAX_TRACKED_MESSAGES)
        }
    }

    // ------------------------------------------------------------------
    // 发送
    // ------------------------------------------------------------------

    override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt {
        val openId = mapper.groupOpenIdOf(botId, groupId)
            ?: throw BotActionException(
                message = "未知群 $groupId：官方 Bot 只能向收到过消息的群发送，或先使用 /qqid group 确认群 openid",
                action = "sendGroupMessage",
                status = "unknown_target",
            )
        return sendTo(QqReplyTarget(appId, QqTargetKind.GROUP, openId, groupId), message)
    }

    override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt {
        val openId = mapper.openIdOf(botId, userId)
            ?: throw BotActionException(
                message = "未知用户 $userId：官方 Bot 只能向与机器人交互过的用户发送",
                action = "sendPrivateMessage",
                status = "unknown_target",
            )
        return sendTo(QqReplyTarget(appId, QqTargetKind.C2C, openId, userId), message)
    }

    private suspend fun sendTo(target: QqReplyTarget, message: Message): MessageReceipt {
        val chunks = QqMessageCodec.encode(message, profile.degradeUnsupported)
        if (chunks.isEmpty()) return MessageReceipt(null)
        // 与 OneBot 的 Chat 流水一致：一条框架消息打一行，格式 [QQ官方][Group:gid] Bot: 内容
        chatLogger.info("{} Bot: {}", locatorOf(target), message.toLogString())
        var firstId: String? = null
        val total = chunks.count { !it.isEmpty }
        var index = 0
        for (chunk in chunks) {
            if (chunk.isEmpty) continue
            val id = sendChunk(target, chunk, chunkIndex = index, chunkTotal = total)
            if (firstId == null) firstId = id
            index++
        }
        return MessageReceipt(firstId)
    }

    /** 聊天日志的位置前缀，与 OneBot 的 `[OneBot][Group:gid]` 对齐。 */
    private fun locatorOf(target: QqReplyTarget): String =
        if (target.kind == QqTargetKind.GROUP) {
            "[QQ官方][Group:${target.mappedId}]"
        } else {
            "[QQ官方][Private]"
        }

    private suspend fun sendChunk(
        target: QqReplyTarget,
        chunk: QqOutgoing,
        allowActive: Boolean = false,
        chunkIndex: Int = 0,
        chunkTotal: Int = 1,
    ): String? {
        val now = System.currentTimeMillis()
        val ref = if (allowActive) null else resolveReplyRef(target, now)
        val media = chunk.media?.let { uploadMedia(target, it) }

        val body = buildJsonObject {
            put("msg_type", chunk.msgType)
            put("content", chunk.text)
            chunk.markdown?.let { buildJsonObject { put("content", it) }.also { md -> put("markdown", md) } }
            chunk.keyboard?.let { put("keyboard", kotlinx.serialization.json.Json.parseToJsonElement(it)) }
            media?.let { putJsonObject("media") { put("file_info", it) } }
            ref?.msgId?.let { put("msg_id", it) }
            ref?.eventId?.let { put("event_id", it) }
            put("msg_seq", nextSeq(ref))
            val quote = chunk.replyTo
            if (quote != null) {
                putJsonObject("message_reference") { put("message_id", quote) }
            }
        }

        val response = try {
            when (target.kind) {
                QqTargetKind.GROUP -> api.sendGroupMessage(target.openId, body)
                QqTargetKind.C2C -> api.sendC2cMessage(target.openId, body)
            }
        } catch (t: kotlinx.coroutines.TimeoutCancellationException) {
            // 超时可能已经送达：按"未知"上报这一片，不猜成功也不猜失败，更不自动重发
            reportChunk(target, chunk, null, top.zoyn.xkbot.api.bot.SendResultStatus.UNKNOWN, chunkIndex, chunkTotal)
            throw t
        } catch (e: BotActionException) {
            // 单聊被动回复窗口官方文档自相矛盾（页头 60 分钟、msg_id 字段 5 分钟），
            // 用时间推断可能过于乐观；这里以服务端错误为准：作废该 msg_id 后按配置降级重发。
            if (e.retcode in EXPIRED_RETCODES && ref?.msgId != null) {
                logger.debug("被动回复被判定过期（{}），作废该 msg_id：{}", e.retcode, ref.msgId)
                synchronized(recentInbound) { recentInbound.remove(targetKey(target)) }
                synchronized(seqCounters) { seqCounters.remove(ref.msgId) }
                if (!profile.allowActiveMessage) {
                    reportChunk(target, chunk, null, top.zoyn.xkbot.api.bot.SendResultStatus.FAILED, chunkIndex, chunkTotal)
                    throw BotActionException(
                        message = passiveReplyExhaustedMessage(target),
                        action = "sendMessage",
                        status = "reply_window_expired",
                        retcode = e.retcode,
                        wording = passiveReplyExhaustedMessage(target),
                    )
                }
                return sendChunk(target, chunk, allowActive = true, chunkIndex = chunkIndex, chunkTotal = chunkTotal)
            }
            // 网络类错误（含超时被接口层包成 network_error）无法确认是否已送达 → 未知；
            // 服务端明确返回的业务失败 → 失败。两者都不算成功，不写入聊天历史。
            val status = if (e.status == "network_error") {
                top.zoyn.xkbot.api.bot.SendResultStatus.UNKNOWN
            } else {
                top.zoyn.xkbot.api.bot.SendResultStatus.FAILED
            }
            reportChunk(target, chunk, null, status, chunkIndex, chunkTotal)
            throw e
        }
        val messageId = response.stringOrNull("id") ?: response.stringOrNull("message_id")
        if (messageId != null) {
            logger.debug(
                "官方 Bot 消息已发送：{} 目标={} 类型={} msgId={} {}",
                if (target.kind == QqTargetKind.GROUP) "群" else "单聊",
                target.mappedId,
                chunk.msgType,
                messageId,
                if (ref == null) "主动消息" else "被动回复",
            )
            rememberMessage(messageId, target)
            // 官方返回 ref_idx，后续引用机器人自己的消息时使用
            (response["ext_info"] as? JsonObject)?.stringOrNull("ref_idx")?.let { refIdx ->
                synchronized(messageTargets) { messageTargets.put(refIdx, target) }
            }
        }
        // 每个物理分片单独上报：整体调用只保留首个 ID，不能代表其余分片
        reportChunk(target, chunk, messageId, top.zoyn.xkbot.api.bot.SendResultStatus.CONFIRMED, chunkIndex, chunkTotal)
        return messageId
    }

    /** 把一个物理分片的实际结果报告给框架级观察者（聊天历史用）。 */
    private suspend fun reportChunk(
        target: QqReplyTarget,
        chunk: QqOutgoing,
        messageId: String?,
        status: top.zoyn.xkbot.api.bot.SendResultStatus,
        chunkIndex: Int,
        chunkTotal: Int,
    ) {
        top.zoyn.xkbot.api.bot.notifySendObserver(
            messageObserver,
            top.zoyn.xkbot.api.bot.SentMessage(
                platform = top.zoyn.xkbot.api.qqbot.QqPlatform.PLATFORM,
                botId = botId,
                conversationType = if (target.kind == QqTargetKind.GROUP) "group" else "private",
                conversationId = target.mappedId.toString(),
                message = if (chunk.markdown != null) {
                    Message.text(chunk.markdown)
                } else {
                    Message.text(chunk.text)
                },
                messageId = messageId,
                chunkIndex = chunkIndex,
                chunkTotal = chunkTotal,
                confirmedAt = System.currentTimeMillis(),
                status = status,
                action = if (target.kind == QqTargetKind.GROUP) "qq_group_message" else "qq_c2c_message",
            ),
        )
    }

    /**
     * 被动回复目标的解析，顺序见类注释。
     */
    private suspend fun resolveReplyRef(target: QqReplyTarget, now: Long): ReplyRef? {
        val context = coroutineContext[QqReplyContext]
        if (context != null && context.target.kind == target.kind && context.target.openId == target.openId) {
            val msgId = context.msgId
            if (msgId != null && usable(target, context.receivedAt, now, msgId)) {
                return ReplyRef(msgId = msgId)
            }
            val eventId = context.eventId
            if (eventId != null) return ReplyRef(eventId = eventId)
        }

        val key = targetKey(target)
        val inbound = synchronized(recentInbound) { recentInbound[key] }
        if (inbound != null && usable(target, inbound.receivedAt, now, inbound.msgId)) {
            return ReplyRef(msgId = inbound.msgId)
        }

        val eventId = synchronized(recentInbound) { pendingEvents.remove(key) }
        if (eventId != null) return ReplyRef(eventId = eventId)

        if (profile.allowActiveMessage) {
            logger.debug("被动回复窗口已过期，按配置发送主动消息：bot={} target={}", appId, target.openId)
            return null
        }

        throw BotActionException(
            message = passiveReplyExhaustedMessage(target),
            action = "sendMessage",
            status = "reply_window_expired",
            wording = passiveReplyExhaustedMessage(target),
        )
    }

    private fun passiveReplyExhaustedMessage(target: QqReplyTarget): String {
        val scope = if (target.kind == QqTargetKind.GROUP) "群 5 分钟 / 5 次" else "单聊 60 分钟 / 4 次"
        return "被动回复窗口已过期（官方限制：$scope）。请等待用户再次触发，或在连接配置里开启「允许主动消息」。"
    }

    /** 判断某条入站消息是否仍可用于被动回复。 */
    private fun usable(target: QqReplyTarget, receivedAt: Long, now: Long, msgId: String): Boolean {
        val window = if (target.kind == QqTargetKind.GROUP) GROUP_REPLY_WINDOW_MS else C2C_REPLY_WINDOW_MS
        val maxReplies = if (target.kind == QqTargetKind.GROUP) GROUP_REPLY_LIMIT else C2C_REPLY_LIMIT
        if (now - receivedAt > window) return false
        val used = synchronized(seqCounters) { seqCounters[msgId] ?: 0 }
        return used < maxReplies
    }

    /** 同一 `msg_id` 的回复序号递增；官方以 `msg_id + msg_seq` 去重。 */
    private fun nextSeq(ref: ReplyRef?): Int {
        val key = ref?.msgId ?: ref?.eventId ?: "active"
        synchronized(seqCounters) {
            val next = (seqCounters[key] ?: 0) + 1
            seqCounters[key] = next
            if (seqCounters.size > MAX_TRACKED_MESSAGES) {
                val it = seqCounters.keys.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
            return next
        }
    }

    // ------------------------------------------------------------------
    // 富媒体
    // ------------------------------------------------------------------

    /** 上传媒体并返回官方 `file_info`。超过 5MB 的 base64 无法内联，分片上传留到后续版本。 */
    private suspend fun uploadMedia(target: QqReplyTarget, media: QqMedia): String {
        val body = buildJsonObject {
            put("file_type", media.fileType)
            when (val source = media.source) {
                is QqMediaSource.Url -> put("url", source.url)
                is QqMediaSource.Base64 -> {
                    put("file_data", source.data)
                    put("file_name", media.filename ?: defaultName(media.fileType))
                }
                is QqMediaSource.LocalFile -> {
                    val bytes = runCatching { java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(source.path)) }
                        .getOrElse {
                            throw BotActionException(
                                message = "读取本地媒体失败：${source.path}（${it.message}）",
                                action = "uploadMedia",
                                status = "io_error",
                            )
                        }
                    if (bytes.size > INLINE_LIMIT_BYTES) {
                        throw BotActionException(
                            message = "媒体文件过大（${bytes.size} 字节），官方内联上传上限 5MB；分片上传暂未支持",
                            action = "uploadMedia",
                            status = "too_large",
                        )
                    }
                    put("file_data", java.util.Base64.getEncoder().encodeToString(bytes))
                    put("file_name", media.filename ?: source.path.substringAfterLast('/'))
                }
            }
            put("srv_send_msg", false)
        }
        val response = when (target.kind) {
            QqTargetKind.GROUP -> api.uploadGroupMedia(target.openId, body)
            QqTargetKind.C2C -> api.uploadC2cMedia(target.openId, body)
        }
        return response.stringOrNull("file_info")
            ?: throw BotActionException(
                message = "上传媒体未返回 file_info：$response",
                action = "uploadMedia",
                status = "failed",
            )
    }

    private fun defaultName(fileType: Int): String = when (fileType) {
        1 -> "image.png"
        2 -> "video.mp4"
        3 -> "voice.silk"
        else -> "file.bin"
    }

    // ------------------------------------------------------------------
    // 撤回
    // ------------------------------------------------------------------

    override suspend fun deleteMessage(messageId: String) {
        val target = synchronized(messageTargets) { messageTargets[messageId] }
        if (target == null) {
            logger.warn("撤回失败：找不到消息 {} 的归属（可能不是本进程发出的消息）", messageId)
            return
        }
        runCatching {
            when (target.kind) {
                QqTargetKind.GROUP -> api.deleteGroupMessage(target.openId, messageId)
                QqTargetKind.C2C -> api.deleteC2cMessage(target.openId, messageId)
            }
        }.onFailure {
            logger.warn("撤回消息 {} 失败：{}", messageId, it.message)
        }
    }

    // ------------------------------------------------------------------
    // 信息查询
    // ------------------------------------------------------------------

    override suspend fun getLoginInfo(): BotLoginInfo = BotLoginInfo(userId = botId, nickname = selfNickname)

    override suspend fun getGroupList(): List<GroupInfo> =
        mapper.list(appId, QqIdKind.GROUP, 200).map { record ->
            GroupInfo(
                groupId = record.mappedId,
                groupName = record.nickname?.takeIf { it.isNotEmpty() } ?: record.openId.take(8),
                memberCount = 0,
                maxMemberCount = 0,
            )
        }

    override suspend fun getGroupInfo(groupId: Long, noCache: Boolean): GroupInfo? {
        val openId = mapper.groupOpenIdOf(botId, groupId) ?: return null
        if (!noCache) {
            synchronized(groupInfoCache) { groupInfoCache[openId] }?.let { return it }
        }
        val response = try {
            api.groupInfo(openId)
        } catch (e: BotActionException) {
            if (e.retcode == "11253") {
                logger.info("群 {} 的信息接口需要白名单，降级为占位数据", groupId)
                val placeholder = GroupInfo(groupId = groupId, groupName = openId.take(8))
                synchronized(groupInfoCache) { groupInfoCache[openId] = placeholder }
                return placeholder
            }
            throw e
        }
        val info = GroupInfo(
            groupId = groupId,
            groupName = response.stringOrNull("group_name").orEmpty(),
            memberCount = response.stringOrNull("group_member_num")?.toIntOrNull() ?: 0,
        )
        synchronized(groupInfoCache) { groupInfoCache[openId] = info }
        return info
    }

    override suspend fun getGroupMemberInfo(groupId: Long, userId: Long, noCache: Boolean): GroupMemberInfo? {
        val groupOpenId = mapper.groupOpenIdOf(botId, groupId) ?: return null
        val memberOpenId = mapper.openIdOf(botId, userId) ?: return null
        val response = api.groupMember(groupOpenId, memberOpenId)
        return parseMember(groupId, userId, memberOpenId, response)
    }

    override suspend fun getGroupMemberList(groupId: Long): List<GroupMemberInfo> {
        val groupOpenId = mapper.groupOpenIdOf(botId, groupId) ?: return emptyList()
        val result = mutableListOf<GroupMemberInfo>()
        var cursor: String? = null
        repeat(MAX_MEMBER_PAGES) {
            val response = api.groupMembers(groupOpenId, cursor)
            val members = response["members"] as? JsonArray ?: return result
            for (element in members) {
                val member = element as? JsonObject ?: continue
                val openId = member.stringOrNull("member_openid") ?: continue
                val mappedId = mapper.resolveUser(appId, openId, member.stringOrNull("union_openid"), member.stringOrNull("username"))
                parseMember(groupId, mappedId, openId, member)?.let { result += it }
            }
            val next = response.stringOrNull("next_cursor").orEmpty()
            if (next.isEmpty()) return result
            cursor = next
        }
        return result
    }

    private fun parseMember(groupId: Long, userId: Long, openId: String, response: JsonObject): GroupMemberInfo? {
        val role = GroupMemberInfo.Role.fromRaw(response.stringOrNull("member_role"))
        return GroupMemberInfo(
            groupId = groupId,
            userId = userId,
            nickname = response.stringOrNull("username").orEmpty(),
            card = "",
            role = role,
            joinTime = parseTimestampSeconds(response.stringOrNull("joined_at")),
            lastSentTime = 0L,
            titleSpecial = "",
        ).also {
            logger.debug("群成员 {} 的 openid={}", userId, openId)
        }
    }

    // ------------------------------------------------------------------
    // 群管理
    // ------------------------------------------------------------------

    override suspend fun setGroupBan(groupId: Long, userId: Long, durationSeconds: Long) {
        val groupOpenId = mapper.groupOpenIdOf(botId, groupId)
            ?: throw BotActionException("未知群 $groupId", action = "setGroupBan", status = "unknown_target")
        val memberOpenId = mapper.openIdOf(botId, userId)
            ?: throw BotActionException("未知用户 $userId", action = "setGroupBan", status = "unknown_target")

        val capped = durationSeconds.coerceAtMost(MAX_MUTE_SECONDS)
        if (durationSeconds > MAX_MUTE_SECONDS) {
            logger.warn("禁言时长 {} 秒超过官方上限，已截断为 {} 秒", durationSeconds, MAX_MUTE_SECONDS)
        }
        val operation = if (capped <= 0L) QqMuteOperationType.DEL else QqMuteOperationType.ADD
        val expireAt = if (capped <= 0L) "" else rfc3339(System.currentTimeMillis() + capped * 1000)

        try {
            api.updateMute(groupOpenId, muteArray(memberOpenId, operation, expireAt))
        } catch (e: BotActionException) {
            // 已在禁言中时 add 可能被拒，改用 update 刷新到期时间
            if (operation == QqMuteOperationType.ADD) {
                logger.debug("禁言 add 失败，改用 update 重试：{}", e.message)
                api.updateMute(groupOpenId, muteArray(memberOpenId, QqMuteOperationType.UPDATE, expireAt))
            } else {
                throw e
            }
        }
    }

    private fun muteArray(memberOpenId: String, op: QqMuteOperationType, expireAt: String): JsonArray =
        buildJsonArray {
            addJsonObject {
                put("op", op.raw)
                put("member_openid", memberOpenId)
                if (expireAt.isNotEmpty()) put("mute_expire_at", expireAt)
            }
        }

    /**
     * 全员禁言在官方 API 中没有写入能力。
     *
     * 官方变更记录（2026-08-10）只新增了「查询用户禁言状态」与「设置用户禁言」两个接口，
     * `restrict_chat_setting` 的写接口只接受 `members` 字段；`global_rule` 仅出现在查询结果里。
     * 这里给出明确指引，而不是让调用方只看到一句"不支持"。
     */
    override suspend fun setGroupWholeBan(groupId: Long, enable: Boolean) {
        throw BotActionException(
            message = "QQ 官方 Bot 不支持全员禁言：官方禁言接口只能按成员设置，" +
                "请改用 QqGroupAdmin.muteMembers 对具体成员禁言（机器人需为群管理员）",
            action = "setGroupWholeBan",
            status = "unsupported",
            wording = "官方未提供全员禁言写入接口，只能对单个成员禁言",
        )
    }

    override suspend fun setGroupKick(groupId: Long, userId: Long, rejectAddRequest: Boolean) {        val groupOpenId = mapper.groupOpenIdOf(botId, groupId)
            ?: throw BotActionException("未知群 $groupId", action = "setGroupKick", status = "unknown_target")
        val memberOpenId = mapper.openIdOf(botId, userId)
            ?: throw BotActionException("未知用户 $userId", action = "setGroupKick", status = "unknown_target")
        api.batchRemoveMembers(
            groupOpenId,
            buildJsonObject {
                putJsonArray("member_openids") { add(memberOpenId) }
                put("add_to_member_blacklist", rejectAddRequest)
            },
        )
    }

    override suspend fun handleGroupRequest(flag: String, subType: String, approve: Boolean, reason: String?) {
        val decoded = QqRequestFlag.decode(flag)
            ?: throw BotActionException(
                message = "无法识别的申请凭据：$flag",
                action = "handleGroupRequest",
                status = "bad_flag",
            )
        val body = buildJsonObject {
            put("op", if (approve) "approve" else "decline")
            put("join_request_id", decoded.joinRequestId)
            if (!approve && !reason.isNullOrEmpty()) put("reject_reason", reason)
        }
        api.approvalJoinRequest(decoded.groupOpenId, decoded.memberOpenId, body)
    }

    // ------------------------------------------------------------------
    // 合并转发（官方无此能力，降级为 Markdown）
    // ------------------------------------------------------------------

    override suspend fun sendGroupForwardMsg(groupId: Long, nodes: List<ForwardNode>) {
        val markdown = QqMessageCodec.encodeForwardAsMarkdown(
            nodes.map { it.nickname to it.content.contentToString() },
        )
        sendGroupMarkdown(groupId, markdown)
    }

    override suspend fun sendPrivateForwardMsg(userId: Long, nodes: List<ForwardNode>) {
        val markdown = QqMessageCodec.encodeForwardAsMarkdown(
            nodes.map { it.nickname to it.content.contentToString() },
        )
        sendPrivateMarkdown(userId, markdown)
    }

    private suspend fun sendGroupMarkdown(groupId: Long, markdown: QqOutgoing) {
        val openId = mapper.groupOpenIdOf(botId, groupId) ?: return
        sendChunk(QqReplyTarget(appId, QqTargetKind.GROUP, openId, groupId), markdown)
    }

    private suspend fun sendPrivateMarkdown(userId: Long, markdown: QqOutgoing) {
        val openId = mapper.openIdOf(botId, userId) ?: return
        sendChunk(QqReplyTarget(appId, QqTargetKind.C2C, openId, userId), markdown)
    }

    // ------------------------------------------------------------------
    // 其它
    // ------------------------------------------------------------------

    override suspend fun ackInteraction(interactionId: String, code: Int) {
        api.ackInteraction(interactionId, code)
    }

    override suspend fun canSendImage(): Boolean = true

    override suspend fun canSendRecord(): Boolean = true

    override suspend fun getStatus(): BotRuntimeStatus = BotRuntimeStatus(
        online = connected,
        good = connected,
        raw = buildMap {
            put("appId", appId)
            put("receiveMode", profile.receiveMode.name)
            put("lastHeartbeatAtMs", lastHeartbeatAtMs.toString())
        },
    )

    override suspend fun cleanCache() {
        synchronized(groupInfoCache) { groupInfoCache.clear() }
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    private fun targetKey(target: QqReplyTarget): String = "${target.kind.name}:${target.openId}"

    private fun <K, V> trim(map: LinkedHashMap<K, V>, max: Int) {
        while (map.size > max) {
            val iterator = map.keys.iterator()
            if (!iterator.hasNext()) return
            iterator.next()
            iterator.remove()
        }
    }

    private fun rfc3339(epochMillis: Long): String =
        java.time.OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(epochMillis), java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun parseTimestampSeconds(raw: String?): Long {
        if (raw.isNullOrEmpty()) return 0L
        return runCatching { java.time.OffsetDateTime.parse(raw).toEpochSecond() }.getOrDefault(0L)
    }

    /** 被动回复引用。 */
    private class ReplyRef(val msgId: String? = null, val eventId: String? = null)

    /** 最近入站消息。 */
    private class RecentInbound(val msgId: String, val receivedAt: Long)

    public companion object {
        /** 群被动回复窗口：5 分钟。 */        public const val GROUP_REPLY_WINDOW_MS: Long = 5 * 60 * 1000L

        /** 单聊被动回复窗口：60 分钟（官方文档存在 5 分钟 / 60 分钟两种说法，按长的实现）。 */
        public const val C2C_REPLY_WINDOW_MS: Long = 60 * 60 * 1000L

        public const val GROUP_REPLY_LIMIT: Int = 5
        public const val C2C_REPLY_LIMIT: Int = 4

        /** 官方最大禁言时长：30 天。 */
        public const val MAX_MUTE_SECONDS: Long = 30L * 24 * 60 * 60

        /** 内联上传上限 5MB。 */
        public const val INLINE_LIMIT_BYTES: Long = 5L * 1024 * 1024

        private const val MAX_TRACKED_TARGETS: Int = 2048
        private const val MAX_TRACKED_MESSAGES: Int = 4096
        private const val MAX_MEMBER_PAGES: Int = 20

        /**
         * 表示"被动回复已过期 / 超次数"的错误码。
         *
         * - `40034005` / `304103`：msg_id 已过期
         * - `40034128`：被动回复时间或次数超限
         */
        private val EXPIRED_RETCODES: Set<String> = setOf("40034005", "304103", "40034128")
    }
}
