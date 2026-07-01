package top.zoyn.xkbot.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class HoconConfigStoreTest {

    @TempDir
    lateinit var tempDir: Path

    private fun store(): HoconConfigStore = HoconConfigStore(
        dataDirectory = tempDir,
        configLoader = HopliteConfigLoader(),
        configSerializer = HoconConfigSerializer(),
    )

    @Test
    fun `save writes config and load reads it back`() {
        val store = store()

        store.save(value = TestConfig(enabled = false, prefix = "!"))

        assertTrue(Files.exists(tempDir.resolve("config.conf")))
        val loaded = store.load(TestConfig::class)
        assertEquals(TestConfig(enabled = false, prefix = "!"), loaded)
    }

    @Test
    fun `update loads transforms writes and returns updated config`() {
        val store = store()
        store.save(value = TestConfig(enabled = true, prefix = "/"))

        val updated = store.update(TestConfig::class) {
            it.copy(enabled = false, prefix = "!")
        }

        assertEquals(TestConfig(enabled = false, prefix = "!"), updated)
        assertEquals(updated, store.load(TestConfig::class))
    }

    @Test
    fun `save creates parent directories for nested config file`() {
        val store = store()

        store.save(file = "nested/config.conf", value = TestConfig(prefix = "#"))

        val target = tempDir.resolve("nested/config.conf")
        assertTrue(Files.exists(target))
        assertEquals(TestConfig(prefix = "#"), store.load(TestConfig::class, "nested/config.conf"))
    }

    @Test
    fun `rejects config file outside plugin data directory`() {
        val store = store()

        assertThrows(IllegalArgumentException::class.java) {
            store.save(file = "../config.conf", value = TestConfig())
        }
    }

    @Test
    fun `rejects absolute config file path`() {
        val store = store()
        val absolute = tempDir.resolve("outside.conf").toAbsolutePath().toString()

        assertThrows(IllegalArgumentException::class.java) {
            store.save(file = absolute, value = TestConfig())
        }
    }

    data class TestConfig(
        val enabled: Boolean = true,
        val prefix: String = "/",
    )
}
