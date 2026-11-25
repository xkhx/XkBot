package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.web.overview.RequestCounts

/**
 * 待处理申请（API-CONTRACT §5 `GET /api/requests` 的条目）。
 *
 * - [id] 即 OneBot 的 `flag`
 * - [kind]：`friend` / `group-add` / `group-invite`
 * - [nickname] / [groupName] 尽力补全，拿不到为空串
 */
@Serializable
public data class PendingRequestDto(
    val id: String,
    val kind: String,
    val botId: Long,
    val userId: Long,
    val nickname: String = "",
    val groupId: Long? = null,
    val groupName: String = "",
    val comment: String = "",
    val at: Long = 0,
    /** OneBot 原始 sub_type（`add` / `invite`），处理加群请求时原样回传；不输出到 JSON。 */
    @Transient val subType: String = "",
) {
    public companion object {
        public const val KIND_FRIEND: String = "friend"
        public const val KIND_GROUP_ADD: String = "group-add"
        public const val KIND_GROUP_INVITE: String = "group-invite"
    }
}

@Serializable
public data class HandleRequestBody(
    val approve: Boolean,
    val reason: String = "",
    val remark: String = "",
)

@Serializable
public data class HandleRequestResult(val ok: Boolean, val message: String = "")

@Serializable
public data class BatchRequestBody(val ids: List<String> = emptyList(), val approve: Boolean)

@Serializable
public data class BatchRequestResult(
    val ok: Boolean,
    val done: Int = 0,
    val failed: Int = 0,
    val message: String = "",
)

/**
 * 申请内存存储（API-CONTRACT §5）。重启丢失可以接受。
 *
 * - 以 `flag`（[PendingRequestDto.id]）去重：重复事件只保留首条
 * - 每个 Bot 最多 [perBotLimit] 条，超出时丢弃该 Bot 最旧的一条
 * - 超过 [ttlMillis]（默认 3 天）自动过期；[list] / [counts] / [purgeExpired] 时清理
 * - 待处理数量变化时回调 [onChanged]（app 侧接到 `requests.changed` 事件）
 */
public class RequestStore(
    private val perBotLimit: Int = 200,
    private val ttlMillis: Long = 3L * 24 * 3600 * 1000,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onChanged: (pending: Int) -> Unit = {},
) {
    private val logger = LoggerFactory.getLogger(RequestStore::class.java)
    private val entries = LinkedHashMap<String, PendingRequestDto>()

    /** 加入一条申请；flag 已存在时忽略并返回 false。 */
    public fun add(request: PendingRequestDto): Boolean {
        val pending = synchronized(entries) {
            purgeLocked()
            if (request.id in entries) return false
            entries[request.id] = request
            val sameBot = entries.values.filter { it.botId == request.botId }
            if (sameBot.size > perBotLimit) {
                sameBot.minByOrNull { it.at }?.let { entries.remove(it.id) }
            }
            entries.size
        }
        notify(pending)
        return true
    }

    /** 原地更新（补全昵称 / 群名）；条目已不存在时忽略。不触发 [onChanged]。 */
    public fun update(id: String, transform: (PendingRequestDto) -> PendingRequestDto) {
        synchronized(entries) {
            val cur = entries[id] ?: return
            entries[id] = transform(cur).copy(id = cur.id)
        }
    }

    public fun get(id: String): PendingRequestDto? = synchronized(entries) {
        purgeLocked()
        entries[id]
    }

    /** 移除一条（处理成功后调用）。 */
    public fun remove(id: String): PendingRequestDto? {
        val (removed, pending) = synchronized(entries) { entries.remove(id) to entries.size }
        if (removed != null) notify(pending)
        return removed
    }

    /** 全部未过期申请，按 [PendingRequestDto.at] 倒序。 */
    public fun list(): List<PendingRequestDto> {
        val (snapshot, purged) = synchronized(entries) {
            val n = purgeLocked()
            entries.values.toList() to n
        }
        if (purged > 0) notify(snapshot.size)
        return snapshot.sortedByDescending { it.at }
    }

    /** 按类型计数（总览用）。 */
    public fun counts(): RequestCounts {
        val all = list()
        return RequestCounts(
            friend = all.count { it.kind == PendingRequestDto.KIND_FRIEND },
            groupAdd = all.count { it.kind == PendingRequestDto.KIND_GROUP_ADD },
            groupInvite = all.count { it.kind == PendingRequestDto.KIND_GROUP_INVITE },
            newestAt = all.firstOrNull()?.at ?: 0,
        )
    }

    public fun size(): Int = synchronized(entries) { entries.size }

    /** 清理过期条目，返回清理数量。 */
    public fun purgeExpired(): Int {
        val (purged, pending) = synchronized(entries) { purgeLocked() to entries.size }
        if (purged > 0) notify(pending)
        return purged
    }

    private fun purgeLocked(): Int {
        val cutoff = clock() - ttlMillis
        val before = entries.size
        entries.values.removeIf { it.at < cutoff }
        return before - entries.size
    }

    private fun notify(pending: Int) {
        try {
            onChanged(pending)
        } catch (t: Throwable) {
            logger.warn("申请变化回调异常: {}", t.message)
        }
    }
}

/**
 * 申请处理服务（`POST /api/requests/{id}`、`POST /api/requests/batch`）。
 *
 * 调用 [BotClient.handleFriendRequest] / [BotClient.handleGroupRequest]：成功后移出存储（触发 `requests.changed`）
 * 并写审计 `request.friend` / `request.group`；Bot 不在线或调用失败返回 `ok=false` 并保留条目（失败也写审计）。
 */
public class RequestService(
    public val store: RequestStore,
    /** 按 selfId 取在线 Bot 的客户端；不在线返回 null。 */
    private val botClient: (botId: Long) -> BotClient?,
    private val audit: AuditLogService? = null,
) {
    private val logger = LoggerFactory.getLogger(RequestService::class.java)

    public fun list(): List<PendingRequestDto> = store.list()

    public suspend fun handle(id: String, body: HandleRequestBody, actor: String? = null): HandleRequestResult {
        val req = store.get(id) ?: return HandleRequestResult(false, "申请不存在或已过期")
        val verb = if (body.approve) "同意" else "拒绝"
        val isFriend = req.kind == PendingRequestDto.KIND_FRIEND
        val target = buildString {
            append("bot=").append(req.botId).append(" user=").append(req.userId)
            if (req.groupId != null) append(" group=").append(req.groupId)
        }
        val client = botClient(req.botId)
        val result = if (client == null) {
            HandleRequestResult(false, "Bot ${req.botId} 不在线")
        } else {
            try {
                if (isFriend) {
                    client.handleFriendRequest(req.id, body.approve, body.remark.takeIf { body.approve && it.isNotBlank() })
                } else {
                    val subType = req.subType.ifBlank {
                        if (req.kind == PendingRequestDto.KIND_GROUP_INVITE) "invite" else "add"
                    }
                    client.handleGroupRequest(req.id, subType, body.approve, body.reason.takeIf { !body.approve && it.isNotBlank() })
                }
                HandleRequestResult(true, "已$verb")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                logger.warn("处理申请失败 id={} kind={}: {}", req.id, req.kind, t.message)
                HandleRequestResult(false, "${verb}失败: ${t.message ?: t::class.simpleName}")
            }
        }
        if (result.ok) store.remove(req.id)
        audit?.record(
            source = "web",
            type = if (isFriend) "request.friend" else "request.group",
            target = target,
            ok = result.ok,
            message = result.message,
            actor = actor,
        )
        return result
    }

    public suspend fun batch(body: BatchRequestBody, actor: String? = null): BatchRequestResult {
        var done = 0
        val errors = mutableListOf<String>()
        for (id in body.ids.distinct()) {
            val r = handle(id, HandleRequestBody(approve = body.approve), actor)
            if (r.ok) done++ else errors += r.message
        }
        val message = when {
            errors.isEmpty() -> ""
            else -> errors.distinct().take(3).joinToString("；")
        }
        return BatchRequestResult(ok = errors.isEmpty(), done = done, failed = errors.size, message = message)
    }
}
