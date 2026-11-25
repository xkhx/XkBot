package top.zoyn.xkbot.protocol.qqbot

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.qqbot.QqIdKind
import top.zoyn.xkbot.api.qqbot.QqIdRecord
import top.zoyn.xkbot.api.qqbot.QqIdStore
import top.zoyn.xkbot.api.qqbot.QqPlatform

/** 内存版 store，用于验证 [QqIdMapper] 的行为，不涉及数据库。 */
private class InMemoryQqIdStore : QqIdStore {
    private val records = mutableListOf<QqIdRecord>()
    var upsertCount = 0
        private set

    override suspend fun get(appId: String, kind: QqIdKind, openId: String): QqIdRecord? =
        records.firstOrNull { it.appId == appId && it.kind == kind && it.openId == openId }

    override suspend fun getByMappedId(appId: String, kind: QqIdKind, mappedId: Long): QqIdRecord? =
        records.firstOrNull { it.appId == appId && it.kind == kind && it.mappedId == mappedId }

    override suspend fun upsert(
        appId: String,
        kind: QqIdKind,
        openId: String,
        unionOpenId: String?,
        nickname: String?,
    ): QqIdRecord {
        upsertCount++
        val existing = get(appId, kind, openId)
        if (existing != null) {
            val updated = existing.copy(
                unionOpenId = unionOpenId?.takeIf { it.isNotEmpty() } ?: existing.unionOpenId,
                nickname = nickname?.takeIf { it.isNotEmpty() } ?: existing.nickname,
                lastSeen = existing.lastSeen + 1,
            )
            records[records.indexOf(existing)] = updated
            return updated
        }
        val base = if (kind == QqIdKind.USER) QqPlatform.USER_ID_BASE else QqPlatform.GROUP_ID_BASE
        val used = records.filter { it.appId == appId && it.kind == kind }
        val next = base + used.size
        val created = QqIdRecord(
            appId = appId,
            kind = kind,
            openId = openId,
            mappedId = next,
            unionOpenId = unionOpenId,
            nickname = nickname,
            firstSeen = 1,
            lastSeen = 1,
        )
        records += created
        return created
    }

    override suspend fun list(appId: String, kind: QqIdKind, limit: Int): List<QqIdRecord> =
        records.filter { it.appId == appId && it.kind == kind }.take(limit)
}

class QqIdMapperTest {

    private val appId = "102030405"

    @Test
    fun `同一 openid 反复解析得到同一数字 ID`() = runBlocking {
        val store = InMemoryQqIdStore()
        val mapper = QqIdMapper(store)

        val first = mapper.resolveUser(appId, "OPENID_A", nickname = "小明")
        val second = mapper.resolveUser(appId, "OPENID_A", nickname = "小明")
        val third = mapper.resolveUser(appId, "OPENID_A", nickname = "小明改名了")

        assertEquals(first, second)
        assertEquals(first, third)
        assertEquals(QqPlatform.USER_ID_BASE, first)
    }

    @Test
    fun `用户与群各自从不同分区起编号`() = runBlocking {
        val store = InMemoryQqIdStore()
        val mapper = QqIdMapper(store)

        val user1 = mapper.resolveUser(appId, "U1")
        val user2 = mapper.resolveUser(appId, "U2")
        val group1 = mapper.resolveGroup(appId, "G1")

        assertEquals(QqPlatform.USER_ID_BASE, user1)
        assertEquals(QqPlatform.USER_ID_BASE + 1, user2)
        assertEquals(QqPlatform.GROUP_ID_BASE, group1)
    }

    @Test
    fun `昵称不变时不重复写库 昵称变化时刷新`() = runBlocking {
        val store = InMemoryQqIdStore()
        val mapper = QqIdMapper(store)

        mapper.resolveUser(appId, "U1", nickname = "小明")
        val afterFirst = store.upsertCount
        mapper.resolveUser(appId, "U1", nickname = "小明")
        assertEquals(afterFirst, store.upsertCount)

        mapper.resolveUser(appId, "U1", nickname = "小明2")
        assertTrue(store.upsertCount > afterFirst)
        assertEquals("小明2", mapper.nicknameOf(appId.toLong(), QqPlatform.USER_ID_BASE))
    }

    @Test
    fun `数字 ID 与 openid 双向可查`() = runBlocking {
        val store = InMemoryQqIdStore()
        val mapper = QqIdMapper(store)

        val userId = mapper.resolveUser(appId, "U1", nickname = "小明")
        val groupId = mapper.resolveGroup(appId, "G1")

        assertEquals("U1", mapper.openIdOf(appId.toLong(), userId))
        assertEquals("G1", mapper.groupOpenIdOf(appId.toLong(), groupId))
        assertEquals("小明", mapper.nicknameOf(appId.toLong(), userId))
    }

    @Test
    fun `union openid 被记录并可查询`() = runBlocking {
        val store = InMemoryQqIdStore()
        val mapper = QqIdMapper(store)

        val userId = mapper.resolveUser(appId, "U1", unionOpenId = "UNION1", nickname = "小明")
        assertEquals("UNION1", mapper.unionOpenIdOf(appId.toLong(), userId))
    }

    @Test
    fun `未分配过的 ID 查询返回 null`() = runBlocking {
        val mapper = QqIdMapper(InMemoryQqIdStore())

        assertNull(mapper.openIdOf(1L, 42L))
        assertNull(mapper.userIdOf(1L, "UNKNOWN"))
        assertNull(mapper.nicknameOf(1L, 42L))
        assertNotNull(mapper.list(appId, QqIdKind.USER))
    }

    @Test
    fun `不同机器人下的同一 openid 得到各自独立的映射`() = runBlocking {
        val store = InMemoryQqIdStore()
        val mapper = QqIdMapper(store)

        val a = mapper.resolveUser("1001", "SAME_OPENID")
        val b = mapper.resolveUser("1002", "SAME_OPENID")

        // openid 按机器人隔离；两个机器人各自分配，互不影响
        assertEquals(QqPlatform.USER_ID_BASE, a)
        assertEquals(QqPlatform.USER_ID_BASE, b)
        assertEquals("SAME_OPENID", mapper.openIdOf(1001L, a))
        assertEquals("SAME_OPENID", mapper.openIdOf(1002L, b))
    }
}
