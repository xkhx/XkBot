package top.zoyn.xkbot.storage

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.config.DatabaseConfig
import top.zoyn.xkbot.config.PoolConfig
import java.util.UUID

/**
 * 用 H2 in-memory 测试 [HikariStorageService] 的 KV CRUD、Flyway baseline、
 * Exposed DDL、schema 隔离。每个测试独立数据库，互不污染。
 */
class HikariStorageServiceTest {

    private lateinit var service: HikariStorageService

    @BeforeEach
    fun setUp() {
        service = HikariStorageService(memoryConfig())
        service.migrate()
    }

    @AfterEach
    fun tearDown() {
        if (this::service.isInitialized) service.close()
    }

    @Test
    fun kv_put_get_roundtrip() = runBlocking {
        val kv = service.kv()
        val payload = "hello".toByteArray()
        kv.put("foo", payload)
        val read = kv.get("foo")
        assertNotNull(read)
        assertArrayEquals(payload, read)
    }

    @Test
    fun kv_remove_returns_true_when_existed_and_false_otherwise() = runBlocking {
        val kv = service.kv()
        kv.put("a", byteArrayOf(1, 2, 3))
        assertTrue(kv.remove("a"))
        assertNull(kv.get("a"))
        assertFalse(kv.remove("a")) // 第二次 remove 已不存在
    }

    @Test
    fun kv_list_with_prefix_returns_sorted() = runBlocking {
        val kv = service.kv()
        kv.put("plugin.foo.b", byteArrayOf(2))
        kv.put("plugin.foo.a", byteArrayOf(1))
        kv.put("plugin.bar.x", byteArrayOf(9))

        val foo = kv.list("plugin.foo.")
        assertEquals(listOf("plugin.foo.a", "plugin.foo.b"), foo)

        val all = kv.list("plugin.")
        assertEquals(listOf("plugin.bar.x", "plugin.foo.a", "plugin.foo.b"), all)
    }

    @Test
    fun kv_value_max_64kb() = runBlocking {
        val kv = service.kv()
        // 64 KB 边界值；KvTable.value 声明为 binary("v", 65535)
        val payload = ByteArray(65535) { (it % 256).toByte() }
        kv.put("big", payload)
        val read = kv.get("big")
        assertNotNull(read)
        assertEquals(65535, read!!.size)
        assertArrayEquals(payload, read)
    }

    @Test
    fun flyway_baseline_runs_idempotently() = runBlocking {
        // 第一次 migrate 在 setUp 已跑；这里再调一次确认幂等
        service.migrate()
        // 顺手验证 KV 还能正常读写
        service.kv().put("idempotent", byteArrayOf(7))
        assertArrayEquals(byteArrayOf(7), service.kv().get("idempotent"))
    }

    @Test
    fun exposed_creates_kv_table_on_first_boot() {
        // setUp 已经构造完 service，KvTable 应已通过 SchemaUtils.create 建出
        service.dataSource().connection.use { conn ->
            conn.prepareStatement("SELECT COUNT(*) FROM xkbot_kv").executeQuery().use { rs ->
                assertTrue(rs.next())
                assertEquals(0, rs.getInt(1))
            }
        }
    }

    @Test
    fun plugin_data_source_h2_isolates_via_schema() {
        // 在 plugin_a / plugin_b 各自 schema 下创建同名表 isolated_table，
        // 互相不可见 → 验证 schema 隔离生效。
        val a = service.pluginDataSource("plugin_a")
        val b = service.pluginDataSource("plugin_b")

        a.connection.use { conn ->
            conn.createStatement().use { stmt ->
                stmt.executeUpdate("CREATE TABLE isolated_table (n INT)")
                stmt.executeUpdate("INSERT INTO isolated_table VALUES (42)")
            }
        }
        b.connection.use { conn ->
            conn.createStatement().use { stmt ->
                // plugin_b 应看不到 plugin_a 的 isolated_table；建一张同名表应成功
                stmt.executeUpdate("CREATE TABLE isolated_table (n INT)")
                stmt.executeUpdate("INSERT INTO isolated_table VALUES (99)")
            }
        }

        // 各自 schema 看到的值
        a.connection.use { conn ->
            conn.prepareStatement("SELECT n FROM isolated_table").executeQuery().use { rs ->
                assertTrue(rs.next())
                assertEquals(42, rs.getInt(1))
            }
        }
        b.connection.use { conn ->
            conn.prepareStatement("SELECT n FROM isolated_table").executeQuery().use { rs ->
                assertTrue(rs.next())
                assertEquals(99, rs.getInt(1))
            }
        }
    }

    private fun memoryConfig(): DatabaseConfig {
        // 每个测试独立数据库；DB_CLOSE_DELAY=-1 让 mem 库在最后一个 conn 关闭后仍存在，
        // 避免 Hikari 借出/归还期间数据库被关掉。
        val name = "test_${UUID.randomUUID().toString().replace("-", "")}"
        return DatabaseConfig(
            driver = "h2",
            url = "jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;MODE=MYSQL;CASE_INSENSITIVE_IDENTIFIERS=TRUE",
            user = "",
            password = "",
            pool = PoolConfig(maxSize = 4, idleTimeoutMillis = 30_000),
        )
    }
}
