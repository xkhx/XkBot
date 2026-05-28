package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate
import top.zoyn.xkbot.api.permission.UserSubject
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.coroutines.CoroutineContext

/**
 * 验证 Web 控制台权限管理面板使用的 LP 列出 / 写入接口。
 *
 * 与 SetNodeTest 共享 H2 数据目录但使用独立 QQ 号段（210_000_xxx）避免冲突。
 */
class LuckPermsPermissionProviderListTest {

    private fun sharedDataDir(): Path = Paths.get("build", "lp-test-libs", "plugin-load")
        .toAbsolutePath()
        .also { Files.createDirectories(it) }

    private lateinit var provider: LuckPermsPermissionProvider
    private lateinit var env: TestProviderEnv

    @BeforeEach
    fun startProvider() {
        env = TestProviderEnv(sharedDataDir())
        provider = LuckPermsPermissionProvider()
        runBlocking { provider.start(env) }
    }

    @AfterEach
    fun stopProvider() {
        runBlocking { provider.stop() }
    }

    @Test
    fun `新用户的 group default 落在 listUserInheritance 而非 listUserNodes`() = runBlocking {
        val subject = UserSubject(210_000_001L)
        // listUserNodes 现在只返回纯权限节点；group.default 是 InheritanceNode，被排除
        val nodes = provider.listUserNodes(subject)
        assertFalse(
            nodes.any { it.key == "group.default" },
            "纯节点列表不应再包含 group.default（它是继承节点）: $nodes",
        )
        // 继承列表里能找到 group.default
        val inherits = provider.listUserInheritance(subject)
        assertTrue(
            inherits.any { it.groupName == "default" },
            "新用户应继承 default 组（落在 listUserInheritance 里）: $inherits",
        )
    }

    @Test
    fun `listUserNodes 返回写入的节点 含 key value 与 contexts`() = runBlocking {
        val subject = UserSubject(210_000_002L)

        // 全局节点
        provider.setNode(subject, "xkbot.list.global", Tristate.TRUE, ContextSet.EMPTY)
        // 群限定节点（FALSE）
        val groupCtx = ContextSet.EMPTY.with("qq-group", "12345")
        provider.setNode(subject, "xkbot.list.scoped", Tristate.FALSE, groupCtx)

        val rows = provider.listUserNodes(subject)
        // LP 默认会附带 group.default 等节点，这里只断言能找到刚写入的两条
        val byKey = rows.groupBy { it.key }
        val global = byKey["xkbot.list.global"]?.firstOrNull()
        assertNotNull(global, "全局节点应被列出: $rows")
        assertTrue(global!!.value)
        assertTrue(global.contexts.isEmpty(), "全局节点应无 ctx: ${global.contexts}")

        val scoped = byKey["xkbot.list.scoped"]?.firstOrNull()
        assertNotNull(scoped, "群限定节点应被列出: $rows")
        assertFalse(scoped!!.value)
        assertEquals("12345", scoped.contexts["qq-group"])
    }

    @Test
    fun `groups 至少包含 default 组`() = runBlocking {
        val groups = provider.groups()
        // LP 启动时会自动创建 default 组
        assertTrue(groups.any { it.name == "default" }, "应包含 default 组: $groups")
    }

    @Test
    fun `listGroupNodes 与 setGroupNode 端到端`() = runBlocking {
        // 给 default 组写一个节点
        provider.setGroupNode("default", "xkbot.group.default-perm", Tristate.TRUE, ContextSet.EMPTY)

        val rows = provider.listGroupNodes("default")
        val target = rows.firstOrNull { it.key == "xkbot.group.default-perm" }
        assertNotNull(target, "应能列出刚写入的组节点: $rows")
        assertTrue(target!!.value)

        // 取消设置
        provider.setGroupNode("default", "xkbot.group.default-perm", Tristate.UNDEFINED, ContextSet.EMPTY)
        val after = provider.listGroupNodes("default")
        assertFalse(
            after.any { it.key == "xkbot.group.default-perm" },
            "unset 后节点应消失: $after",
        )
    }

    @Test
    fun `listGroupNodes 不存在的组返回空列表`() = runBlocking {
        val rows = provider.listGroupNodes("never-was-this-group")
        assertEquals(emptyList<NodeRow>(), rows)
    }

    @Test
    fun `setGroupNode 不存在的组抛 IllegalArgumentException`() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                provider.setGroupNode("never-was-this-group", "any.node", Tristate.TRUE, ContextSet.EMPTY)
            }
        }
    }

    private class TestProviderEnv(
        override val dataDirectory: Path,
    ) : ProviderEnv {
        override val configSnapshot: Map<String, Any?> = emptyMap()
        override val logger = LoggerFactory.getLogger("LuckPermsPermissionProviderListTest")
        override val coroutineContext: CoroutineContext = Dispatchers.Default
        override val classLoader: ClassLoader = LuckPermsPermissionProviderListTest::class.java.classLoader
    }
}
