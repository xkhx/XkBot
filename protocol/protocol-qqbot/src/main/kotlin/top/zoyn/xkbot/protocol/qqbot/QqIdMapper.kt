package top.zoyn.xkbot.protocol.qqbot

import top.zoyn.xkbot.api.qqbot.QqIdKind
import top.zoyn.xkbot.api.qqbot.QqIdRecord
import top.zoyn.xkbot.api.qqbot.QqIdStore
import top.zoyn.xkbot.api.qqbot.QqOfficialIds

/**
 * openid ↔ 数字 ID 的映射门面，供事件分发与插件查询共用。
 *
 * - 对上层暴露 [QqOfficialIds]，插件拿到的数字 ID 与 OneBot 侧用法一致
 * - 对内提供 [resolveUser] / [resolveGroup]，事件分发时把 openid 换成数字 ID
 *
 * 命中内存 LRU，未命中才落到 [store]；写操作统一走 `upsert`，保证同一 openid 的映射稳定。
 */
public class QqIdMapper(
    private val store: QqIdStore,
    cacheCapacity: Int = 8192,
) : QqOfficialIds {

    private val toId: BoundedCache<String, Long> = BoundedCache(cacheCapacity)
    private val toOpenId: BoundedCache<String, String> = BoundedCache(cacheCapacity)
    private val nicknames: BoundedCache<String, String> = BoundedCache(cacheCapacity)

    // ------------------------------------------------------------------
    // 事件分发使用
    // ------------------------------------------------------------------

    /** 把用户 openid 换成数字 ID，并顺带刷新昵称与 union openid。 */
    public suspend fun resolveUser(
        appId: String,
        openId: String,
        unionOpenId: String? = null,
        nickname: String? = null,
    ): Long = resolve(appId, QqIdKind.USER, openId, unionOpenId, nickname).mappedId

    /** 把群 openid 换成数字 ID。 */
    public suspend fun resolveGroup(
        appId: String,
        openId: String,
        nickname: String? = null,
    ): Long = resolve(appId, QqIdKind.GROUP, openId, null, nickname).mappedId

    /** 完整记录查询，`/qqid` 命令使用。 */
    public suspend fun record(appId: String, kind: QqIdKind, openId: String): QqIdRecord? =
        store.get(appId, kind, openId)

    /** 按数字 ID 反查完整记录，`/qqid` 命令使用。 */
    public suspend fun recordByMappedId(appId: String, kind: QqIdKind, mappedId: Long): QqIdRecord? =
        store.getByMappedId(appId, kind, mappedId)

    /** 列出某个机器人下的映射，`/qqid` 命令使用。 */
    public suspend fun list(appId: String, kind: QqIdKind, limit: Int = 50): List<QqIdRecord> =
        store.list(appId, kind, limit)

    // ------------------------------------------------------------------
    // QqOfficialIds
    // ------------------------------------------------------------------

    override suspend fun openIdOf(botId: Long, userId: Long): String? {
        val appId = botId.toString()
        val key = reverseKey(appId, QqIdKind.USER, userId)
        toOpenId.get(key)?.let { return it }
        val record = store.getByMappedId(appId, QqIdKind.USER, userId) ?: return null
        toOpenId.put(key, record.openId)
        toId.put(forwardKey(appId, QqIdKind.USER, record.openId), userId)
        return record.openId
    }

    override suspend fun groupOpenIdOf(botId: Long, groupId: Long): String? {
        val appId = botId.toString()
        val key = reverseKey(appId, QqIdKind.GROUP, groupId)
        toOpenId.get(key)?.let { return it }
        val record = store.getByMappedId(appId, QqIdKind.GROUP, groupId) ?: return null
        toOpenId.put(key, record.openId)
        toId.put(forwardKey(appId, QqIdKind.GROUP, record.openId), groupId)
        return record.openId
    }

    override suspend fun unionOpenIdOf(botId: Long, userId: Long): String? =
        store.getByMappedId(botId.toString(), QqIdKind.USER, userId)?.unionOpenId

    override suspend fun userIdOf(botId: Long, openId: String): Long? =
        store.get(botId.toString(), QqIdKind.USER, openId)?.mappedId

    override suspend fun groupIdOf(botId: Long, openId: String): Long? =
        store.get(botId.toString(), QqIdKind.GROUP, openId)?.mappedId

    override suspend fun nicknameOf(botId: Long, userId: Long): String? {
        val appId = botId.toString()
        val key = reverseKey(appId, QqIdKind.USER, userId)
        nicknames.get(key)?.let { return it }
        val record = store.getByMappedId(appId, QqIdKind.USER, userId) ?: return null
        record.nickname?.let { nicknames.put(key, it) }
        return record.nickname
    }

    // ------------------------------------------------------------------
    // 内部
    // ------------------------------------------------------------------

    private suspend fun resolve(
        appId: String,
        kind: QqIdKind,
        openId: String,
        unionOpenId: String?,
        nickname: String?,
    ): QqIdRecord {
        val key = forwardKey(appId, kind, openId)
        val cachedId = toId.get(key)
        if (cachedId != null) {
            val knownNickname = nicknames.get(reverseKey(appId, kind, cachedId))
            // 昵称没变化且没有新的 union openid 时直接命中缓存，避免每条消息都写库
            val needRefresh = !unionOpenId.isNullOrEmpty() || (!nickname.isNullOrEmpty() && nickname != knownNickname)
            if (!needRefresh) {
                return QqIdRecord(
                    appId = appId,
                    kind = kind,
                    openId = openId,
                    mappedId = cachedId,
                    nickname = knownNickname,
                )
            }
        }
        val record = store.upsert(appId, kind, openId, unionOpenId, nickname)
        toId.put(key, record.mappedId)
        toOpenId.put(reverseKey(appId, kind, record.mappedId), openId)
        record.nickname?.let { nicknames.put(reverseKey(appId, kind, record.mappedId), it) }
        return record
    }

    private fun forwardKey(appId: String, kind: QqIdKind, openId: String): String =
        "$appId|${kind.name}|$openId"

    private fun reverseKey(appId: String, kind: QqIdKind, mappedId: Long): String =
        "$appId|${kind.name}|$mappedId"

    /** 简易 LRU：并发读写用 synchronized 保护，容量满时淘汰最久未用项。 */
    private class BoundedCache<K, V>(private val capacity: Int) {
        private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > capacity
        }

        fun get(key: K): V? = synchronized(map) { map[key] }

        fun put(key: K, value: V) {
            synchronized(map) { map[key] = value }
        }
    }
}
