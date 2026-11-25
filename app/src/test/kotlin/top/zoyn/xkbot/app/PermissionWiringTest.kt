package top.zoyn.xkbot.app

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.permission.GroupRole
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.UserSubject
import top.zoyn.xkbot.api.permission.permissionContext
import top.zoyn.xkbot.api.permission.permissionSubject
import top.zoyn.xkbot.config.XkBotConfig
import top.zoyn.xkbot.permission.DefaultPermissionManager
import top.zoyn.xkbot.permission.SimplePermissionRegistry
import top.zoyn.xkbot.permission.xkperm.XkPermProvider
import java.nio.file.Path
import java.util.UUID

/**
 * 应用侧的权限装配（对照 docs/XKPERM-PLAN.md §7）：默认配置指向内置 xkperm，
 * 把 provider 交给 [DefaultPermissionManager] 后能正常激活并暴露 admin。
 */
class PermissionWiringTest {

    private lateinit var dataSource: HikariDataSource

    private class NoopBus : EventBus {
        override fun <E : Event> subscribe(
            eventType: Class<E>,
            priority: EventPriority,
            listener: suspend (E) -> Unit,
        ): ListenerRegistration = ListenerRegistration { }

        override suspend fun publish(event: Event) = Unit
    }

    private class FakeEnv(override val configSnapshot: Map<String, Any?>) : ProviderEnv {
        private val bus = NoopBus()
        override val dataDirectory: Path = Path.of("build", "test-permission-wiring")
        override val logger: org.slf4j.Logger = org.slf4j.LoggerFactory.getLogger("test-permission-wiring")
        override val coroutineContext = kotlinx.coroutines.Dispatchers.Default
        override val classLoader: ClassLoader = javaClass.classLoader
        override val eventBus: EventBus get() = bus
    }

    @BeforeEach
    fun setUp() {
        dataSource = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = "jdbc:h2:mem:xkperm-wiring-${UUID.randomUUID()};DB_CLOSE_DELAY=-1;MODE=MYSQL"
                driverClassName = "org.h2.Driver"
                maximumPoolSize = 4
            },
        )
    }

    @AfterEach
    fun tearDown() {
        dataSource.close()
    }

    @Test
    fun `默认配置使用内置 xkperm`() {
        val config = XkBotConfig()
        assertEquals("xkperm", config.permission.provider)
        assertTrue(config.permission.superusers.isEmpty())
    }

    @Test
    fun `注册后能激活 xkperm 并暴露 admin`() = runBlocking {
        val manager = DefaultPermissionManager(SimplePermissionRegistry())
        manager.register(XkPermProvider(dataSource))

        val active = manager.activate("xkperm", FakeEnv(mapOf("superusers" to listOf(999L))))

        assertEquals("xkperm", active.id)
        // 启动日志的 provider 标签依赖这个值（Permission.XkPerm）
        assertEquals("XkPerm", active.logTag)
        assertNotNull(active.admin(), "xkperm 必须支持管理能力")
    }

    @Test
    fun `超级管理员绕过检查，普通用户无授权时拒绝`() = runBlocking {
        val manager = DefaultPermissionManager(SimplePermissionRegistry())
        manager.register(XkPermProvider(dataSource))
        manager.activate("xkperm", FakeEnv(mapOf("superusers" to listOf(999L))))

        assertTrue(manager.service.hasPermission(UserSubject(999L), "xkbot.anything"))
        assertFalse(manager.service.hasPermission(UserSubject(10001L), "xkbot.anything"))

        // 组身份主体也走同一套判定，不应因为没数据而抛错
        val member = manager.service.hasPermission(
            top.zoyn.xkbot.api.permission.GroupMemberSubject(42L, 10001L, GroupRole.MEMBER),
            "xkbot.anything",
        )
        assertFalse(member)
    }

    /**
     * 群消息 → `permissionSubject()` / `permissionContext()` → 判定 的整条链。
     *
     * 覆盖「群里只有管理员能用的节点」：协议层把 `sender.role` 丢进 `senderRole`
     * （OneBot / QQ 官方 Bot 各自有测试），这里验证它一路变成 `qq-role` 并命中内置身份组。
     */
    @Test
    fun `群消息的 senderRole 派生成 qq-role 并让内置身份组生效`() = runBlocking {
        val manager = DefaultPermissionManager(SimplePermissionRegistry())
        manager.register(XkPermProvider(dataSource))
        val active = manager.activate("xkperm", FakeEnv(emptyMap()))
        active.admin()!!.setNode(
            top.zoyn.xkbot.api.permission.Holder.Group("qq.admin"),
            "fun.adminonly",
            true,
            top.zoyn.xkbot.api.permission.PermScope.Global,
        )

        val adminEvent = groupEvent(senderId = 10001L, role = "admin")
        val memberEvent = groupEvent(senderId = 20002L, role = "member")
        val unknownEvent = groupEvent(senderId = 30003L, role = null)

        // 上下文里应带 qq-group / qq-role；身份未知时不写 qq-role
        assertEquals("42", adminEvent.permissionContext().toMap()["qq-group"])
        assertEquals("admin", adminEvent.permissionContext().toMap()["qq-role"])
        assertEquals(null, unknownEvent.permissionContext().toMap()["qq-role"])

        val adminAllowed = manager.service.hasPermission(
            adminEvent.permissionSubject(),
            "fun.adminonly",
            adminEvent.permissionContext(),
        )
        val memberAllowed = manager.service.hasPermission(
            memberEvent.permissionSubject(),
            "fun.adminonly",
            memberEvent.permissionContext(),
        )
        assertTrue(adminAllowed, "群管理员应通过 qq.admin 的授权")
        assertFalse(memberAllowed, "普通成员不应拿到 qq.admin 的授权")
    }

    private class TestBot(override val client: top.zoyn.xkbot.api.bot.BotClient) :
        top.zoyn.xkbot.api.bot.Bot {
        override val id: Long = 1L
        override val platform: String = "test"
    }

    /** 只实现发消息两个抽象方法，其余能力走 BotClient 的 default（抛 Unsupported）。 */
    private class NoopClient : top.zoyn.xkbot.api.bot.BotClient {
        override suspend fun sendPrivateMessage(
            userId: Long,
            message: top.zoyn.xkbot.api.message.Message,
        ): top.zoyn.xkbot.api.bot.MessageReceipt = top.zoyn.xkbot.api.bot.MessageReceipt()

        override suspend fun sendGroupMessage(
            groupId: Long,
            message: top.zoyn.xkbot.api.message.Message,
        ): top.zoyn.xkbot.api.bot.MessageReceipt = top.zoyn.xkbot.api.bot.MessageReceipt()
    }

    private fun groupEvent(senderId: Long, role: String?): top.zoyn.xkbot.api.event.GroupMessageEvent =
        top.zoyn.xkbot.api.event.GroupMessageEvent(
            bot = TestBot(NoopClient()),
            groupId = 42L,
            senderId = senderId,
            senderNickname = "tester",
            message = top.zoyn.xkbot.api.message.Message.text(""),
            messageId = "m-$senderId",
            senderRole = role,
        )
}
