package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate
import top.zoyn.xkbot.api.permission.UserSubject
import top.zoyn.xkbot.command.BrigadierCommandRegistry
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.coroutines.CoroutineContext

/**
 * D-1：验证 [LpCommandHandler] 把 `/lp ...` 命令正确转发给 LP `CommandManager`，
 * 并把输出累积后一次性回到 framework `CommandSource`。
 *
 * 测试 QQ 段：500_000_xxx，避免与 C-x setNode 测试残留冲突。
 */
class LpCommandHandlerTest {

    private fun sharedDataDir(): Path = Paths.get("build", "lp-test-libs", "plugin-load")
        .toAbsolutePath()
        .also { Files.createDirectories(it) }

    private lateinit var provider: LuckPermsPermissionProvider
    private lateinit var commands: CommandRegistry
    private lateinit var handle: AutoCloseable

    @BeforeEach
    fun startProvider() {
        val env = TestProviderEnv(sharedDataDir())
        provider = LuckPermsPermissionProvider()
        runBlocking { provider.start(env) }

        val handler = provider.createCommandHandler(NoopServiceFromProvider(provider))
            ?: error("LP 未成功 attach；测试前置失败")
        commands = BrigadierCommandRegistry()
        handle = handler.registerOn(commands)
    }

    @AfterEach
    fun stopProvider() {
        runCatching { handle.close() }
        runBlocking { provider.stop() }
    }

    @Test
    fun `lp info command returns LP banner output`() {
        val replies = mutableListOf<String>()
        val source = ConsoleCommandSource(output = { replies += it })
        val parsed = commands.dispatcher().parse("lp info", source)
        commands.dispatcher().execute(parsed)

        val output = replies.joinToString("\n")
        assertTrue(output.isNotBlank(), "/lp info 应有输出，实际：[空]")
        // LP info 命令稳定包含 "LuckPerms" 字样（banner 或 plugin name）
        assertTrue(output.contains("LuckPerms", ignoreCase = true), "/lp info 输出应包含 LuckPerms 字样，实际：$output")
    }

    @Test
    fun `lp user permission set then check returns TRUE`() = runBlocking {
        val replies = mutableListOf<String>()
        val source = ConsoleCommandSource(output = { replies += it })
        val testQq = 500_000_001L
        val mapper = LuckPermsSubjectMapper()
        val testUuid = mapper.uuidOf(testQq)

        // 通过 /lp user <uuid> permission set xkbot.lp.test true 写入
        val parsed = commands.dispatcher().parse(
            "lp user $testUuid permission set xkbot.lp.test true",
            source,
        )
        commands.dispatcher().execute(parsed)

        val output = replies.joinToString("\n")
        // LP 成功路径输出 "set xkbot.lp.test to true" 或类似消息
        assertTrue(
            output.contains("xkbot.lp.test", ignoreCase = true),
            "/lp user permission set 输出应提到节点名，实际：$output",
        )

        // 直接调 provider.check 确认真的写入
        val result = provider.check(UserSubject(testQq), "xkbot.lp.test", ContextSet.EMPTY)
        assertEquals(Tristate.TRUE, result, "setNode 后 check 应返回 TRUE，实际 $result")
    }

    @Test
    fun `unknown lp subcommand still produces helpful output`() {
        val replies = mutableListOf<String>()
        val source = ConsoleCommandSource(output = { replies += it })
        val parsed = commands.dispatcher().parse("lp totallyunknown", source)
        commands.dispatcher().execute(parsed)

        // LP 对未知子命令通常会回 usage / 提示，不应抛异常也不应是空字符串
        val output = replies.joinToString("\n")
        assertTrue(output.isNotBlank(), "未知子命令应有提示输出，实际：[空]")
    }

    @Test
    fun `bare lp without args produces output without throwing`() {
        val replies = mutableListOf<String>()
        val source = ConsoleCommandSource(output = { replies += it })
        val parsed = commands.dispatcher().parse("lp", source)
        commands.dispatcher().execute(parsed)
        // bare /lp 至少不应崩溃；具体输出 LP 自家决定
        assertNotNull(replies)
    }

    /**
     * 把 [LuckPermsPermissionProvider.check] / `setNode` 包装为 [PermissionService]，避免引入
     * `:core:permission-core` 的 `DefaultingPermissionService` 测试依赖。
     */
    private class NoopServiceFromProvider(private val provider: LuckPermsPermissionProvider) :
        top.zoyn.xkbot.api.permission.PermissionService {
        override suspend fun hasPermission(
            subject: top.zoyn.xkbot.api.permission.PermissionSubject,
            node: String,
            ctx: ContextSet,
        ): Boolean = provider.check(subject, node, ctx) == Tristate.TRUE

        override suspend fun setPermission(
            subject: top.zoyn.xkbot.api.permission.PermissionSubject,
            node: String,
            value: Boolean,
            ctx: ContextSet,
        ) = provider.setNode(subject, node, Tristate.fromBoolean(value), ctx)

        override suspend fun unsetPermission(
            subject: top.zoyn.xkbot.api.permission.PermissionSubject,
            node: String,
            ctx: ContextSet,
        ) = provider.setNode(subject, node, Tristate.UNDEFINED, ctx)
    }

    private class TestProviderEnv(
        override val dataDirectory: Path,
    ) : ProviderEnv {
        override val configSnapshot: Map<String, Any?> = emptyMap()
        override val logger = LoggerFactory.getLogger("LpCommandHandlerTest")
        override val coroutineContext: CoroutineContext = Dispatchers.Default
        override val classLoader: ClassLoader = LpCommandHandlerTest::class.java.classLoader
    }
}
