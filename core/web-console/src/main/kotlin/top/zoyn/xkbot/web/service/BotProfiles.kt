package top.zoyn.xkbot.web.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.event.FriendRequestEvent
import top.zoyn.xkbot.api.event.GroupRequestEvent

/**
 * Bot 资料缓存：昵称、协议端名称与版本、好友数、群数、群名表。
 *
 * - 由 app 侧在 Bot 上线时与每 [REFRESH_INTERVAL_MS] 调用 [refresh]
 * - 每项查询独立、带超时；失败只打 debug 并保留上一次的值，**不抛异常**
 * - Bot 下线后仍保留最后一次资料，总览里断开的 Bot 也能显示昵称
 */
public class BotProfileCache(
    private val clock: () -> Long = System::currentTimeMillis,
    private val callTimeoutMs: Long = 10_000L,
) {
    public data class Profile(
        val nickname: String = "",
        val app: String = "",
        val appVersion: String = "",
        val protocolVersion: String = "",
        val friendCount: Int = 0,
        val groupCount: Int = 0,
        val groupNames: Map<Long, String> = emptyMap(),
        val refreshedAt: Long = 0,
    )

    private val logger = LoggerFactory.getLogger(BotProfileCache::class.java)
    private val profiles = java.util.concurrent.ConcurrentHashMap<Long, Profile>()

    public fun get(botId: Long): Profile? = profiles[botId]

    /** 资料是否需要刷新（从未刷新或已超过 [maxAgeMs]）。 */
    public fun isStale(botId: Long, maxAgeMs: Long = REFRESH_INTERVAL_MS): Boolean {
        val p = profiles[botId] ?: return true
        return clock() - p.refreshedAt >= maxAgeMs
    }

    /** 拉取并更新 [botId] 的资料。任何一项失败都不影响其它项，也不抛异常（取消除外）。 */
    public suspend fun refresh(botId: Long, client: BotClient) {
        val old = profiles[botId] ?: Profile()
        val login = call("getLoginInfo") { client.getLoginInfo() }
        val version = call("getVersionInfo") { client.getVersionInfo() }
        val friends = call("getFriendList") { client.getFriendList() }
        val groups = call("getGroupList") { client.getGroupList() }
        profiles[botId] = old.copy(
            nickname = login?.nickname?.takeIf { it.isNotBlank() } ?: old.nickname,
            app = version?.appName ?: old.app,
            appVersion = version?.appVersion ?: old.appVersion,
            protocolVersion = version?.protocolVersion ?: old.protocolVersion,
            friendCount = friends?.size ?: old.friendCount,
            groupCount = groups?.size ?: old.groupCount,
            groupNames = groups?.associate { it.groupId to it.groupName } ?: old.groupNames,
            refreshedAt = clock(),
        )
    }

    private suspend fun <T> call(name: String, block: suspend () -> T): T? = try {
        withTimeout(callTimeoutMs) { block() }
    } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
        logger.debug("刷新 Bot 资料超时: {}", name)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        logger.debug("刷新 Bot 资料失败 {}: {}", name, t.message)
        null
    }

    public companion object {
        public const val REFRESH_INTERVAL_MS: Long = 10 * 60_000L
    }
}

/**
 * 把 [FriendRequestEvent] / [GroupRequestEvent] 转成 [PendingRequestDto] 存入 [RequestStore]，
 * 并在 [scope] 里异步补全昵称（`getStrangerInfo`）与群名（[BotProfileCache] 已缓存的群列表），
 * 不阻塞事件分发。补全失败保持空串。
 */
public class RequestIngest(
    private val store: RequestStore,
    private val profiles: BotProfileCache?,
    private val scope: CoroutineScope,
    private val lookupTimeoutMs: Long = 5_000L,
) {
    public fun onFriendRequest(e: FriendRequestEvent) {
        val dto = PendingRequestDto(
            id = e.flag,
            kind = PendingRequestDto.KIND_FRIEND,
            botId = e.bot.id,
            userId = e.userId,
            comment = e.comment,
            at = e.timestamp,
        )
        if (store.add(dto)) enrich(dto, e.bot)
    }

    public fun onGroupRequest(e: GroupRequestEvent) {
        val invite = e.subType == GroupRequestEvent.SubType.INVITE
        val dto = PendingRequestDto(
            id = e.flag,
            kind = if (invite) PendingRequestDto.KIND_GROUP_INVITE else PendingRequestDto.KIND_GROUP_ADD,
            botId = e.bot.id,
            userId = e.userId,
            groupId = e.groupId,
            groupName = profiles?.get(e.bot.id)?.groupNames?.get(e.groupId).orEmpty(),
            comment = e.comment,
            at = e.timestamp,
            subType = e.subType.raw.ifBlank { if (invite) "invite" else "add" },
        )
        if (store.add(dto)) enrich(dto, e.bot)
    }

    private fun enrich(dto: PendingRequestDto, bot: Bot) {
        scope.launch {
            val nickname = try {
                withTimeout(lookupTimeoutMs) { bot.client.getStrangerInfo(dto.userId)?.nickname }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (!nickname.isNullOrBlank()) store.update(dto.id) { it.copy(nickname = nickname) }
        }
    }
}
