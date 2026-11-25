package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.UserSubject
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.coroutines.CoroutineContext

/**
 * 主组查询与节点到期解析。
 *
 * 与其他 LP 测试共享 H2 数据目录，使用独立 QQ 号段（220_000_xxx）。
 */
class LuckPermsPermissionProviderPrimaryGroupTest {

    private fun sharedDataDir(): Path = Paths.get("build", "lp-test-libs", "plugin-load")
        .toAbsolutePath()
        .also { Files.createDirectories(it) }

    @Test
    fun `新用户主组为 default`() = runBlocking {
        val provider = LuckPermsPermissionProvider()
        provider.start(TestProviderEnv(sharedDataDir()))
        try {
            assertEquals("default", provider.getUserPrimaryGroup(UserSubject(220_000_001L)))
        } finally {
            provider.stop()
        }
    }

    @Test
    fun `未 attach 时主组返回 null 不抛异常`() = runBlocking {
        assertNull(LuckPermsPermissionProvider().getUserPrimaryGroup(UserSubject(220_000_002L)))
    }

    @Test
    fun `nodeRowFromMap 读取 expiry 缺省为 null`() {
        val provider = LuckPermsPermissionProvider()
        val temp = provider.nodeRowFromMap(
            mapOf("key" to "a.b", "value" to true, "contexts" to emptyMap<String, String>(), "expiry" to 1_700_000_000_123L),
        )
        assertEquals(1_700_000_000_123L, temp.expiry)
        val perm = provider.nodeRowFromMap(
            mapOf("key" to "a.b", "value" to false, "contexts" to mapOf("qq-group" to "1")),
        )
        assertNull(perm.expiry)
        assertEquals(mapOf("qq-group" to "1"), perm.contexts)
    }

    private class TestProviderEnv(
        override val dataDirectory: Path,
    ) : ProviderEnv {
        override val configSnapshot: Map<String, Any?> = emptyMap()
        override val logger = LoggerFactory.getLogger("LuckPermsPermissionProviderPrimaryGroupTest")
        override val coroutineContext: CoroutineContext = Dispatchers.Default
        override val classLoader: ClassLoader = LuckPermsPermissionProviderPrimaryGroupTest::class.java.classLoader
    }
}
