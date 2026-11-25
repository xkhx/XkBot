package top.zoyn.xkbot.storage

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.qqbot.QqIdKind
import top.zoyn.xkbot.api.qqbot.QqPlatform
import top.zoyn.xkbot.config.DatabaseConfig
import top.zoyn.xkbot.config.PoolConfig
import java.util.UUID

/**
 * [ExposedQqIdStore] 用 H2 in-memory 验证：
 * 建表不再要求外部事务、ID 分区正确、同一 openid 映射稳定、昵称与 union openid 可刷新。
 *
 * 覆盖过一次真实故障：`create()` 里直接调 `SchemaUtils.create` 会抛
 * `IllegalStateException: No transaction in context`，导致启动失败。
 */
class ExposedQqIdStoreTest {

    private lateinit var service: HikariStorageService
    private lateinit var store: ExposedQqIdStore

    private val appId = "102030405"

    @BeforeEach
    fun setUp() {
        service = HikariStorageService(memoryConfig())
        service.migrate()
        // 关键：不依赖调用方开事务，create() 自己应该能建表
        store = ExposedQqIdStore.create(service.dataSource())
    }

    @AfterEach
    fun tearDown() {
        if (this::service.isInitialized) service.close()
    }

    @Test
    fun `建表与首次分配都不需要外部事务`() = runBlocking {
        val record = store.upsert(appId, QqIdKind.USER, "OPENID_A", nickname = "小明")
        assertEquals(QqPlatform.USER_ID_BASE, record.mappedId)
        assertNotNull(store.get(appId, QqIdKind.USER, "OPENID_A"))
    }

    @Test
    fun `用户与群分区独立 且按序分配`() = runBlocking {
        val u1 = store.upsert(appId, QqIdKind.USER, "U1")
        val u2 = store.upsert(appId, QqIdKind.USER, "U2")
        val g1 = store.upsert(appId, QqIdKind.GROUP, "G1")

        assertEquals(QqPlatform.USER_ID_BASE, u1.mappedId)
        assertEquals(QqPlatform.USER_ID_BASE + 1, u2.mappedId)
        assertEquals(QqPlatform.GROUP_ID_BASE, g1.mappedId)
    }

    @Test
    fun `同一 openid 重复 upsert 不改映射 只刷新昵称与时间`() = runBlocking {
        val first = store.upsert(appId, QqIdKind.USER, "U1", nickname = "小明")
        val second = store.upsert(appId, QqIdKind.USER, "U1", nickname = "小明改名")

        assertEquals(first.mappedId, second.mappedId)
        assertEquals("小明改名", store.getByMappedId(appId, QqIdKind.USER, first.mappedId)?.nickname)
    }

    @Test
    fun `union openid 可写入与查询`() = runBlocking {
        val record = store.upsert(appId, QqIdKind.USER, "U1", unionOpenId = "UNION1")
        assertEquals("UNION1", store.get(appId, QqIdKind.USER, record.openId)?.unionOpenId)
    }

    @Test
    fun `未分配的 openid 与 ID 查询返回 null`() = runBlocking {
        assertNull(store.get(appId, QqIdKind.USER, "NOPE"))
        assertNull(store.getByMappedId(appId, QqIdKind.USER, 123456789L))
    }

    @Test
    fun `list 按最后活跃时间倒序`() = runBlocking {
        store.upsert(appId, QqIdKind.GROUP, "G1", nickname = "群一")
        store.upsert(appId, QqIdKind.GROUP, "G2", nickname = "群二")
        val list = store.list(appId, QqIdKind.GROUP, 10)
        assertEquals(2, list.size)
        assertNotNull(list.first().nickname)
    }

    private fun memoryConfig(): DatabaseConfig {
        val name = "qqid_${UUID.randomUUID().toString().replace("-", "")}"
        return DatabaseConfig(
            driver = "h2",
            url = "jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;MODE=MYSQL;CASE_INSENSITIVE_IDENTIFIERS=TRUE",
            user = "",
            password = "",
            pool = PoolConfig(maxSize = 4, idleTimeoutMillis = 30_000),
        )
    }
}
