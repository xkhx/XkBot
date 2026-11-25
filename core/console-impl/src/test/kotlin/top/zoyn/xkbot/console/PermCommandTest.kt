package top.zoyn.xkbot.console

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.ExecuteResult
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.Holder
import top.zoyn.xkbot.api.permission.PermScope
import top.zoyn.xkbot.api.permission.PermissionAdmin
import top.zoyn.xkbot.api.permission.PermissionDeclaration
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.UserSubject
import top.zoyn.xkbot.command.BrigadierCommandRegistry
import top.zoyn.xkbot.permission.xkperm.XkPermProvider
import java.nio.file.Path
import java.util.UUID

/**
 * `/perm` 命令树（对照 `docs/XKPERM-PLAN.md` §6 与 §12.3）：真实 brigadier dispatcher + 真实 H2 admin。
 */
class PermCommandTest {

    private lateinit var dataSource: HikariDataSource
    private lateinit var provider: XkPermProvider
    private lateinit var admin: PermissionAdmin
    private lateinit var permissions: TestPermissionService
    private lateinit var declarations: TestRegistry

    private val sent = mutableListOf<String>()

    // ------------------------------------------------------------------
    // 测试装配
    // ------------------------------------------------------------------

    private class TestPermissionService(var allow: Boolean) : PermissionService {
        override suspend fun hasPermission(
            subject: PermissionSubject,
            node: String,
            ctx: ContextSet,
        ): Boolean = allow

        override suspend fun setPermission(
            subject: PermissionSubject,
            node: String,
            value: Boolean,
            ctx: ContextSet,
        ) = Unit

        override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = Unit
    }

    private class TestRegistry : PermissionRegistry {
        private val map = mutableMapOf<String, PermissionDeclaration>()

        fun declare(all: List<PermissionDeclaration>) = all.forEach { map[it.node] = it }

        override fun register(permission: PermissionDeclaration) {
            map[permission.node] = permission
        }

        override fun unregister(node: String) {
            map.remove(node)
        }

        override fun defaultValue(node: String): Boolean? = map[node]?.defaultValue

        override fun all(): List<PermissionDeclaration> = map.values.sortedBy { it.node }
    }

    private class RecordingClient : BotClient {
        val sent = mutableListOf<String>()

        override suspend fun sendPrivateMessage(userId: Long, message: Message): MessageReceipt {
            sent += message.contentToString()
            return MessageReceipt()
        }

        override suspend fun sendGroupMessage(groupId: Long, message: Message): MessageReceipt {
            sent += message.contentToString()
            return MessageReceipt()
        }
    }

    private class TestBot(override val client: BotClient) : Bot {
        override val id: Long = 1L
        override val platform: String = "test"
    }

    private class NoopBus : EventBus {
        override fun <E : Event> subscribe(
            eventType: Class<E>,
            priority: EventPriority,
            listener: suspend (E) -> Unit,
        ): ListenerRegistration = ListenerRegistration { }

        override suspend fun publish(event: Event) = Unit
    }

    private class FakeEnv(
        override val configSnapshot: Map<String, Any?> = emptyMap(),
    ) : ProviderEnv {
        private val bus = NoopBus()
        override val dataDirectory: Path = Path.of("build", "test-perm-command")
        override val logger: org.slf4j.Logger = org.slf4j.LoggerFactory.getLogger("test-perm-command")
        override val coroutineContext = kotlinx.coroutines.Dispatchers.Default
        override val classLoader: ClassLoader = javaClass.classLoader
        override val eventBus: EventBus get() = bus
    }

    @BeforeEach
    fun setUp() = runBlocking {
        dataSource = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = "jdbc:h2:mem:perm-cmd-${UUID.randomUUID()};DB_CLOSE_DELAY=-1;MODE=MYSQL"
                driverClassName = "org.h2.Driver"
                maximumPoolSize = 4
            },
        )
        provider = XkPermProvider(dataSource)
        provider.start(FakeEnv(mapOf("superusers" to listOf(999L))))
        admin = assertNotNull(provider.admin(), "xkperm 必须支持管理").let { provider.admin()!! }
        permissions = TestPermissionService(allow = true)
        declarations = TestRegistry()
        declarations.declare(PermCommand.declarations())
        sent.clear()
    }

    @AfterEach
    fun tearDown() = runBlocking {
        provider.stop()
        dataSource.close()
    }

    private fun registry(): BrigadierCommandRegistry {
        val registry = BrigadierCommandRegistry()
        registry.register(PermCommand.build(admin, declarations))
        return registry
    }

    private fun groupSource(groupId: Long, qq: Long = 20002L): MessageCommandSource {
        val client = RecordingClient()
        val bot = TestBot(client)
        val event = GroupMessageEvent(
            bot = bot,
            groupId = groupId,
            senderId = qq,
            senderNickname = "tester",
            message = Message.text(""),
            messageId = "m-${UUID.randomUUID()}",
        )
        // 让回复也进同一个列表，断言更直观
        val source = MessageCommandSource(bot, event, UserSubject(qq), permissions)
        return source
    }

    private fun privateSource(qq: Long = 20002L): MessageCommandSource {
        val bot = TestBot(RecordingClient())
        val event = PrivateMessageEvent(
            bot = bot,
            senderId = qq,
            senderNickname = "tester",
            message = Message.text(""),
            messageId = "m-${UUID.randomUUID()}",
        )
        return MessageCommandSource(bot, event, UserSubject(qq), permissions)
    }

    private fun consoleSource(): ConsoleCommandSource = ConsoleCommandSource { sent += it }

    /** 从 MessageCommandSource 抓取回复：事件 reply 走 BotClient。 */
    private fun repliesOf(source: CommandSource): List<String> = runBlocking {
        when (source) {
            is MessageCommandSource -> {
                val event = source.event
                val bot = event.bot
                (bot.client as RecordingClient).sent
            }

            else -> sent
        }
    }

    // ------------------------------------------------------------------
    // §12.3
    // ------------------------------------------------------------------

    @Test
    fun `1 没有 view 权限时命令不匹配`() = runBlocking {
        permissions.allow = false
        // 控制台恒有权限（等同 OP），所以用普通用户源验证 requires
        val result = registry().execute("perm check fun.dice 10001", privateSource())
        assertEquals(ExecuteResult.NotMatched, result)
    }

    @Test
    fun `2 -here 写入本群作用域，私聊报错`() = runBlocking {
        val groupRegistry = registry()
        val groupSource = groupSource(groupId = 123L)
        groupRegistry.execute("perm user 10001 set fun.* false -here", groupSource)

        val entries = admin.listNodes(Holder.User(10001L))
        assertEquals(1, entries.size, "应写入一条节点")
        assertEquals(PermScope.QqGroup(123L), entries.single().scope)
        assertEquals(false, entries.single().value)
        assertTrue(
            repliesOf(groupSource).any { it.contains("群 123") },
            "回复应说明写入的群作用域：${repliesOf(groupSource)}",
        )

        // 私聊中 -here 不可用
        val privateRegistry = registry()
        val privateSource = privateSource()
        privateRegistry.execute("perm user 10001 set fun.other false -here", privateSource)
        assertTrue(
            repliesOf(privateSource).any { it.contains("私聊中不能使用 -here") },
            "私聊应提示改用 -g：${repliesOf(privateSource)}",
        )
        assertTrue(
            admin.listNodes(Holder.User(10001L)).none { it.node == "fun.other" },
            "私聊报错时不应写入数据",
        )
    }

    @Test
    fun `3 -g 与 -t 决定作用域和过期时间`() = runBlocking {
        val before = System.currentTimeMillis()
        registry().execute("perm user 10002 set fun.* false -g 123 -t 1h30m", consoleSource())

        val entry = admin.listNodes(Holder.User(10002L)).single()
        assertEquals(PermScope.QqGroup(123L), entry.scope)
        val expiresAt = assertNotNull(entry.expiresAt).let { entry.expiresAt!! }
        val expected = before + 90 * 60 * 1000L
        assertTrue(
            kotlin.math.abs(expiresAt - expected) < 10_000,
            "过期时间应约为 1h30m 后：实际 $expiresAt，期望 $expected",
        )
    }

    @Test
    fun `4 set 不带值等于 true`() = runBlocking {
        registry().execute("perm user 10003 set fun.dice", consoleSource())
        assertEquals(true, admin.listNodes(Holder.User(10003L)).single().value)
    }

    @Test
    fun `5 -here 与 -g 同时给报错`() = runBlocking {
        val source = groupSource(groupId = 123L)
        registry().execute("perm user 10004 set fun.x false -here -g 123", source)
        assertTrue(
            repliesOf(source).any { it.contains("不能同时使用") },
            "应提示二选一：${repliesOf(source)}",
        )
        assertTrue(admin.listNodes(Holder.User(10004L)).isEmpty(), "报错时不应写入数据")
    }

    @Test
    fun `6 创建组后继承不存在的父组报错`() = runBlocking {
        val r = registry()
        r.execute("perm group vip create", consoleSource())
        assertTrue(admin.groups().any { it.name == "vip" }, "vip 应已创建")

        r.execute("perm group vip parent add base", consoleSource())
        assertTrue(
            sent.any { it.contains("权限组不存在") },
            "应报权限组不存在：$sent",
        )
    }

    @Test
    fun `7 group list 标记内置组，default 不可删除`() = runBlocking {
        val r = registry()
        r.execute("perm group list", consoleSource())
        assertTrue(sent.any { it.contains("[内置]") }, "列表应标注内置组：$sent")

        sent.clear()
        r.execute("perm group default delete", consoleSource())
        assertTrue(sent.any { it.contains("内置组不可删除") }, "应拒绝删除内置组：$sent")
        assertTrue(admin.groups().any { it.name == "default" }, "default 应仍然存在")
    }

    @Test
    fun `8 check 输出层名与来源`() = runBlocking {
        admin.setNode(Holder.User(10010L), "fun.*", false, PermScope.Global)
        registry().execute("perm check fun.dice 10010", consoleSource())

        val text = sent.joinToString("\n")
        assertTrue(text.contains("拒绝"), "应显示判定结果：$text")
        assertTrue(text.contains("L2 用户全局"), "应显示层名：$text")
        assertTrue(text.contains("用户 10010"), "应显示来源：$text")
    }

    @Test
    fun `9 nodes 按前缀过滤`() = runBlocking {
        declarations.register(PermissionDeclaration("samples.echo.ping", "回声", false))
        declarations.register(PermissionDeclaration("samples.echo.admin", "管理", false))
        declarations.register(PermissionDeclaration("other.node", "其他", false))

        registry().execute("perm nodes samples.", consoleSource())
        val text = sent.joinToString("\n")
        assertTrue(text.contains("samples.echo.ping"), text)
        assertTrue(text.contains("samples.echo.admin"), text)
        assertTrue(!text.contains("other.node"), "前缀外的节点不应出现：$text")
    }

    @Test
    fun `10 多字符 flag -here 能被识别`() = runBlocking {
        val source = groupSource(groupId = 456L)
        registry().execute("perm group default set fun.multi false -here", source)

        val entry = admin.listNodes(Holder.Group("default")).single()
        assertEquals(PermScope.QqGroup(456L), entry.scope)
        assertEquals(false, entry.value)
    }

    @Test
    fun `11 check 对超级管理员显示超级管理员 且不重复列出命中项`() = runBlocking {
        registry().execute("perm check fun.dice 999", consoleSource())
        val text = sent.joinToString("\n")
        assertTrue(text.contains("超级管理员"), "超级管理员应直接放行：$text")

        sent.clear()
        admin.setNode(Holder.User(10010L), "fun.*", false, PermScope.Global)
        registry().execute("perm check fun.dice 10010", consoleSource())
        val normal = sent.joinToString("\n")
        assertTrue(normal.contains("同层其他候选：无"), "单条候选时不应把命中项自己列出来：$normal")
    }

    @Test
    fun `12 check 打印判定上下文 身份未知时显式说明按成员处理`() = runBlocking {
        val r = registry()
        r.execute("perm check fun.dice 10010 -g 123456", consoleSource())
        assertTrue(
            sent.joinToString("\n").contains("判定上下文：群 123456 · 身份 成员(member，身份未知按成员处理)"),
            "控制台没有群身份，应说明按成员处理：$sent",
        )

        sent.clear()
        r.execute("perm check fun.dice 10010", consoleSource())
        assertTrue(
            sent.joinToString("\n").contains("判定上下文：全局 · 身份 无（全局判定不涉及身份组）"),
            "全局判定不该提到身份组：$sent",
        )
    }
}
