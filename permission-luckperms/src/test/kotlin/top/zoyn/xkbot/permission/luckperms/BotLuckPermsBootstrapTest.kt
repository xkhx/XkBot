package top.zoyn.xkbot.permission.luckperms

import me.lucko.luckperms.common.plugin.bootstrap.LuckPermsBootstrap
import net.luckperms.api.platform.Platform
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import java.nio.file.Path
import java.util.UUID

/**
 * 验证阶段 1（M6a）下 [BotLuckPermsBootstrap] 的接口契约可被满足，
 * 不触发 LP plugin 实际启动。
 */
class BotLuckPermsBootstrapTest {

    private lateinit var bootstrap: BotLuckPermsBootstrap

    @AfterEach
    fun tearDown() {
        if (this::bootstrap.isInitialized) {
            bootstrap.shutdown()
        }
    }

    @Test
    fun `instantiate succeeds and implements LuckPermsBootstrap`(@TempDir dataDir: Path) {
        bootstrap = BotLuckPermsBootstrap(
            dataDirectory = dataDir,
            slf4jLogger = LoggerFactory.getLogger("test"),
            version = "0.1.0-test",
        )
        // 静态类型已声明实现 LuckPermsBootstrap；这里通过 cast 验证赋值兼容即可。
        @Suppress("USELESS_IS_CHECK")
        assertTrue((bootstrap as Any) is LuckPermsBootstrap, "should implement LuckPermsBootstrap")
        assertEquals(Platform.Type.STANDALONE, bootstrap.type)
        assertEquals("xkbot", bootstrap.serverBrand)
        assertEquals("0.1.0-test", bootstrap.version)
        assertEquals(dataDir, bootstrap.dataDirectory)
    }

    @Test
    fun `scheduler exposes async executor`(@TempDir dataDir: Path) {
        bootstrap = BotLuckPermsBootstrap(
            dataDirectory = dataDir,
            slf4jLogger = LoggerFactory.getLogger("test"),
            version = "test",
        )
        assertNotNull(bootstrap.scheduler.async())
        assertNotNull(bootstrap.scheduler.sync())
    }

    @Test
    fun `player lookup returns empty for stage 1`(@TempDir dataDir: Path) {
        bootstrap = BotLuckPermsBootstrap(
            dataDirectory = dataDir,
            slf4jLogger = LoggerFactory.getLogger("test"),
            version = "test",
        )
        assertFalse(bootstrap.getPlayer(UUID.randomUUID()).isPresent)
        assertFalse(bootstrap.lookupUniqueId("anything").isPresent)
        assertFalse(bootstrap.lookupUsername(UUID.randomUUID()).isPresent)
        assertEquals(0, bootstrap.playerCount)
        assertTrue(bootstrap.playerList.isEmpty())
        assertTrue(bootstrap.onlinePlayers.isEmpty())
        assertFalse(bootstrap.isPlayerOnline(UUID.randomUUID()))
    }
}
