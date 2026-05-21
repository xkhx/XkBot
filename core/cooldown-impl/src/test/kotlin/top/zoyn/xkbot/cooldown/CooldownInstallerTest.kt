package top.zoyn.xkbot.cooldown

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.cooldown.CooldownAcquireResult
import top.zoyn.xkbot.api.command.cooldown.CooldownKey
import top.zoyn.xkbot.api.command.cooldown.cooldown
import top.zoyn.xkbot.config.DatabaseConfig
import top.zoyn.xkbot.config.PoolConfig
import top.zoyn.xkbot.storage.HikariStorageService
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * 验证 [CooldownInstaller] 在 attach 之后：
 * - 持久化 FixedWindow 真的写盘并能在再次 attach 时回填；
 * - shutdown 之后回到 fallback factory（不持久化能继续工作）。
 */
class CooldownInstallerTest {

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
        runCatching { CooldownInstaller.shutdown() }
        scope.cancel()
        storage.close()
    }

    @Test
    fun `attach 之后持久化 FixedWindow 跨重启续命`() = runBlocking {
        // 第一阶段：attach、acquire 一次，shutdown
        CooldownInstaller.attach(storage, scope)
        val cd1 = cooldown("e2e") {
            window = 60.seconds
            capacity = 1
            persistent = true
            key { CooldownKey.string("alice") }
        }
        assertEquals(CooldownAcquireResult.Acquired, cd1.tryAcquire(ConsoleCommandSource()))
        // 关停时 join 在途写
        CooldownInstaller.shutdown()

        // 第二阶段：再 attach，再创建同名 cooldown，应回填到"已用 1 次"，再 acquire 失败
        CooldownInstaller.attach(storage, scope)
        val cd2 = cooldown("e2e") {
            window = 60.seconds
            capacity = 1
            persistent = true
            key { CooldownKey.string("alice") }
        }
        val r = cd2.tryAcquire(ConsoleCommandSource())
        assertTrue(r is CooldownAcquireResult.Cooling, "回填后应处于冷却中，但拿到 $r")
    }

    @Test
    fun `非持久化 cooldown 不写盘`() = runBlocking {
        CooldownInstaller.attach(storage, scope)
        val cd = cooldown("memory-only") {
            window = 1.seconds
            capacity = 1
            // persistent 默认 false
            key { CooldownKey.string("k") }
        }
        cd.tryAcquire(ConsoleCommandSource())
        CooldownInstaller.shutdown()

        // 重启后应该是新桶，可以再 acquire 一次
        CooldownInstaller.attach(storage, scope)
        val cd2 = cooldown("memory-only") {
            window = 1.seconds
            capacity = 1
            key { CooldownKey.string("k") }
        }
        assertEquals(CooldownAcquireResult.Acquired, cd2.tryAcquire(ConsoleCommandSource()))
    }

    private fun memoryConfig(): DatabaseConfig {
        val name = "cooldown_e2e_${UUID.randomUUID().toString().replace("-", "")}"
        return DatabaseConfig(
            driver = "h2",
            url = "jdbc:h2:mem:$name;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE;MODE=MYSQL;CASE_INSENSITIVE_IDENTIFIERS=TRUE",
            user = "",
            password = "",
            pool = PoolConfig(maxSize = 4, idleTimeoutMillis = 30_000),
        )
    }
}
