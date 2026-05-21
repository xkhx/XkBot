package top.zoyn.xkbot.cooldown

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.config.DatabaseConfig
import top.zoyn.xkbot.config.PoolConfig
import top.zoyn.xkbot.cooldown.strategies.FixedWindowSnapshot
import top.zoyn.xkbot.storage.HikariStorageService
import java.util.UUID

class PersistentBucketStoreTest {

    private lateinit var storage: HikariStorageService
    private val supervisor = SupervisorJob()
    private val scope = CoroutineScope(supervisor + Dispatchers.IO)

    @BeforeEach
    fun setUp() {
        storage = HikariStorageService(memoryConfig())
        storage.migrate()
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        storage.close()
    }

    @Test
    fun `写入后回填快照一致`() {
        val store = PersistentBucketStore(storage.kv(), scope)
        val snap = FixedWindowSnapshot(windowStartMs = 12345L, remaining = 7)
        store.scheduleWrite(PersistentBucketStore.keyFor("cd1", "u:42"), snap)
        store.joinPending()

        val collected = mutableListOf<Pair<String, FixedWindowSnapshot>>()
        store.restoreAll("cd1") { kvKey, restored ->
            collected += kvKey to restored
        }
        assertEquals(1, collected.size)
        assertEquals(snap, collected.single().second)
        assertEquals("u:42", PersistentBucketStore.extractEncodedKey("cd1", collected.single().first))
        store.close()
    }

    @Test
    fun `不同 cooldown name 的 key 互不干扰`() {
        val store = PersistentBucketStore(storage.kv(), scope)
        store.scheduleWrite(PersistentBucketStore.keyFor("cdA", "k1"), FixedWindowSnapshot(1L, 1))
        store.scheduleWrite(PersistentBucketStore.keyFor("cdB", "k1"), FixedWindowSnapshot(2L, 2))
        store.joinPending()

        var aCount = 0
        var bCount = 0
        store.restoreAll("cdA") { _, _ -> aCount++ }
        store.restoreAll("cdB") { _, _ -> bCount++ }
        assertEquals(1, aCount)
        assertEquals(1, bCount)
        store.close()
    }

    private fun memoryConfig(): DatabaseConfig {
        val name = "cooldown_test_${UUID.randomUUID().toString().replace("-", "")}"
        return DatabaseConfig(
            driver = "h2",
            url = "jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;MODE=MYSQL;CASE_INSENSITIVE_IDENTIFIERS=TRUE",
            user = "",
            password = "",
            pool = PoolConfig(maxSize = 4, idleTimeoutMillis = 30_000),
        )
    }
}
