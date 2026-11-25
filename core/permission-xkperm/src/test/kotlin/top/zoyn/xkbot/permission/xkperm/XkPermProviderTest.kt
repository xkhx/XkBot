package top.zoyn.xkbot.permission.xkperm

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import top.zoyn.xkbot.api.permission.GroupRole
import top.zoyn.xkbot.api.permission.Holder
import top.zoyn.xkbot.api.permission.PermScope
import top.zoyn.xkbot.api.permission.PermissionAdminException
import top.zoyn.xkbot.api.permission.PermissionChangedEvent
import top.zoyn.xkbot.api.permission.PermissionContextKeys
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate
import top.zoyn.xkbot.api.permission.UserSubject
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Provider / Admin 的存储与语义（对照 docs/XKPERM-PLAN.md §12.2），真实 H2 内存库。
 */
class XkPermProviderTest {

    private lateinit var dataSource: HikariDataSource
    private lateinit var env: FakeEnv
    private var now: Long = 1_700_000_000_000L

    private class RecordingBus : EventBus {
        val events = CopyOnWriteArrayList<Event>()

        override fun <E : Event> subscribe(
            eventType: Class<E>,
            priority: EventPriority,
            listener: suspend (E) -> Unit,
        ): ListenerRegistration = ListenerRegistration { }

        override suspend fun publish(event: Event) {
            events += event
        }
    }

    private inner class FakeEnv(override val configSnapshot: Map<String, Any?>) : ProviderEnv {
        val bus = RecordingBus()
        override val dataDirectory: Path = Path.of("build", "test-xkperm")
        override val logger: org.slf4j.Logger = org.slf4j.LoggerFactory.getLogger("test-xkperm")
        override val coroutineContext = kotlinx.coroutines.Dispatchers.Default
        override val classLoader: ClassLoader = javaClass.classLoader
        override val eventBus: EventBus get() = bus
    }

    @BeforeEach
    fun setUp() {
        dataSource = HikariDataSource(
            HikariConfig().apply {
                jdbcUrl = "jdbc:h2:mem:xkperm-${UUID.randomUUID()};DB_CLOSE_DELAY=-1;MODE=MYSQL"
                driverClassName = "org.h2.Driver"
                maximumPoolSize = 4
            },
        )
        env = FakeEnv(mapOf("superusers" to listOf(999L)))
        now = 1_700_000_000_000L
    }

    @AfterEach
    fun tearDown() {
        dataSource.close()
    }

    private suspend fun provider(): XkPermProvider =
        XkPermProvider(dataSource) { now }.also { it.start(env) }

    private fun admin(p: XkPermProvider) = requireNotNull(p.admin())

    // ---------------- 1 ----------------

    @Test
    fun `首次启动创建 4 个内置组 再次启动不重复`() = runBlocking {
        val p1 = provider()
        val groups = p1.groups()
        assertEquals(4, groups.size, "内置组：$groups")
        assertTrue(groups.all { it.builtin })
        assertEquals(setOf("default", "qq.member", "qq.admin", "qq.owner"), groups.map { it.name }.toSet())
        p1.stop()

        val p2 = provider()
        assertEquals(4, p2.groups().size, "重复启动不应重复创建")
        p2.stop()
    }

    // ---------------- 2 ----------------

    @Test
    fun `setNode 后立即生效 unsetNode 后回到 UNDEFINED`() = runBlocking {
        val p = provider()
        val admin = admin(p)
        val u = UserSubject(10001L)

        assertEquals(Tristate.UNDEFINED, p.check(u, "fun.dice", ContextSet.EMPTY))
        admin.setNode(Holder.User(10001L), "fun.dice", true)
        assertEquals(Tristate.TRUE, p.check(u, "fun.dice", ContextSet.EMPTY))

        assertTrue(admin.unsetNode(Holder.User(10001L), "fun.dice", PermScope.Global))
        assertEquals(Tristate.UNDEFINED, p.check(u, "fun.dice", ContextSet.EMPTY))
        p.stop()
    }

    // ---------------- 3 ----------------

    @Test
    fun `新实例连同一个库能看到已有数据`() = runBlocking {
        val p1 = provider()
        admin(p1).setNode(Holder.User(10001L), "x", true)
        p1.stop()

        val p2 = provider()
        assertEquals(Tristate.TRUE, p2.check(UserSubject(10001L), "x", ContextSet.EMPTY))
        p2.stop()
    }

    // ---------------- 4 ----------------

    @Test
    fun `过期节点到点后不再命中`() = runBlocking {
        val p = provider()
        val admin = admin(p)
        admin.setNode(
            holder = Holder.User(10001L),
            node = "x",
            value = true,
            scope = PermScope.Global,
            expiresAt = now + 60 * 60 * 1000,
        )
        assertEquals(Tristate.TRUE, p.check(UserSubject(10001L), "x", ContextSet.EMPTY))

        now += 61 * 60 * 1000
        assertEquals(Tristate.UNDEFINED, p.check(UserSubject(10001L), "x", ContextSet.EMPTY))
        p.stop()
    }

    // ---------------- 5 ----------------

    @Test
    fun `删除自定义组会连带清理节点与继承关系`() = runBlocking {
        val p = provider()
        val admin = admin(p)
        admin.createGroup("vip", weight = 5)
        admin.createGroup("base")
        admin.setNode(Holder.Group("vip"), "x", true)
        admin.addParent(Holder.Group("vip"), "base")
        admin.addParent(Holder.User(10001L), "vip")

        assertTrue(admin.deleteGroup("vip"))
        assertNull(p.groupOf("vip"))
        assertEquals(emptyList<Any>(), admin.listNodes(Holder.Group("vip")).toList())
        assertEquals(emptyList<Any>(), admin.members("vip").toList())
        assertEquals(emptyList<Any>(), admin.listParents(Holder.Group("base")).toList())
        p.stop()
    }

    // ---------------- 6 ----------------

    @Test
    fun `非法操作抛异常且不留下数据`() = runBlocking {
        val p = provider()
        val admin = admin(p)

        assertThrows(PermissionAdminException::class.java) {
            runBlocking { admin.deleteGroup("default") }
        }
        assertThrows(PermissionAdminException::class.java) {
            runBlocking { admin.addParent(Holder.User(10001L), "default") }
        }
        assertThrows(PermissionAdminException::class.java) {
            runBlocking { admin.createGroup("list") }
        }
        assertThrows(PermissionAdminException::class.java) {
            runBlocking { admin.createGroup("qq.custom") }
        }
        assertThrows(PermissionAdminException::class.java) {
            runBlocking { admin.setNode(Holder.User(10001L), "a..b", true) }
        }

        admin.createGroup("g1")
        admin.createGroup("g2")
        assertThrows(PermissionAdminException::class.java) {
            runBlocking { admin.addParent(Holder.Group("g1"), "g2", PermScope.QqGroup(123)) }
        }
        admin.addParent(Holder.Group("g1"), "g2")
        assertThrows(PermissionAdminException::class.java) {
            runBlocking { admin.addParent(Holder.Group("g2"), "g1") }
        }
        assertThrows(PermissionAdminException::class.java) {
            runBlocking { admin.addParent(Holder.Group("g1"), "g1") }
        }
        assertThrows(PermissionAdminException::class.java) {
            runBlocking { admin.setNode(Holder.User(10001L), "x", true, expiresAt = now - 1) }
        }

        // 库里没有残留：g2 的父组不应包含 g1（成环被拒）
        assertEquals(emptyList<Any>(), admin.listParents(Holder.Group("g2")).toList())
        assertEquals(4 + 2, p.groups().size, "内置 4 + g1/g2")
        p.stop()
    }

    // ---------------- 7 ----------------

    @Test
    fun `群主体的 setNode 写入群作用域 且 ctx 里的群号优先`() = runBlocking {
        val p = provider()
        val admin = admin(p)
        val subject = GroupMemberSubject(groupId = 123L, userId = 10001L)

        p.setNode(subject, "x", Tristate.TRUE, ContextSet.EMPTY)
        assertEquals(Tristate.TRUE, p.check(subject, "x", ContextSet.EMPTY))
        assertEquals(Tristate.UNDEFINED, p.check(UserSubject(10001L), "x", ContextSet.EMPTY), "应只在本群生效")

        // ctx 显式群号优先于 subject 的群号
        p.setNode(subject, "y", Tristate.TRUE, ContextSet.EMPTY.with(PermissionContextKeys.QQ_GROUP, "456"))
        assertEquals(
            Tristate.TRUE,
            p.check(UserSubject(10001L), "y", ContextSet.EMPTY.with(PermissionContextKeys.QQ_GROUP, "456")),
        )
        assertEquals(Tristate.UNDEFINED, p.check(UserSubject(10001L), "y", ContextSet.EMPTY))
        p.stop()
    }

    // ---------------- 8 ----------------

    @Test
    fun `写操作发布 PermissionChangedEvent`() = runBlocking {
        val p = provider()
        val admin = admin(p)
        admin.setNode(Holder.User(10001L), "x", true)
        admin.createGroup("vip")

        val events = env.bus.events.filterIsInstance<PermissionChangedEvent>()
        assertTrue(events.any { it.kind == PermissionChangedEvent.Kind.NODE_SET && it.node == "x" })
        assertTrue(events.any { it.kind == PermissionChangedEvent.Kind.GROUP_CREATE && it.holderId == "vip" })
        val nodeEvent = events.first { it.kind == PermissionChangedEvent.Kind.NODE_SET }
        assertEquals(PermissionChangedEvent.HolderType.USER, nodeEvent.holderType)
        assertEquals("10001", nodeEvent.holderId)
        assertEquals(0L, nodeEvent.scope)
        p.stop()
    }

    // ---------------- 9 ----------------

    @Test
    fun `超级管理员从 configSnapshot 读取 支持数字与字符串`() = runBlocking {
        env = FakeEnv(mapOf("superusers" to listOf(999, 888L, "777")))
        val p = provider()
        listOf(999L, 888L, 777L).forEach {
            assertEquals(Tristate.TRUE, p.check(UserSubject(it), "any.node", ContextSet.EMPTY), "superuser $it")
        }
        assertEquals(Tristate.UNDEFINED, p.check(UserSubject(1L), "any.node", ContextSet.EMPTY))
        p.stop()
    }

    @Test
    fun `explain 对超级管理员也返回 superuser`() = runBlocking {
        env = FakeEnv(mapOf("superusers" to listOf(999L)))
        val p = provider()
        val admin = p.admin()!!

        val asSuperuser = admin.explain(999L, null, GroupRole.UNKNOWN, "any.node")
        assertEquals(Tristate.TRUE, asSuperuser.result)
        assertEquals(true, asSuperuser.superuser, "判定解释要跟真实判定一致，不能漏掉超级管理员")

        val normal = admin.explain(1L, null, GroupRole.UNKNOWN, "any.node")
        assertEquals(false, normal.superuser)
        assertEquals(Tristate.UNDEFINED, normal.result)
        p.stop()
    }

    // ---------------- 10 ----------------

    @Test
    fun `权限服务的 addParent 经 admin 生效`() = runBlocking {
        val p = provider()
        admin(p).createGroup("vip")
        admin(p).setNode(Holder.Group("vip"), "fun.dice", true)

        val service = top.zoyn.xkbot.permission.DefaultingPermissionService({ p }, top.zoyn.xkbot.permission.SimplePermissionRegistry())
        assertTrue(service.addParent(UserSubject(10001L), "vip"))
        assertEquals(Tristate.TRUE, p.check(UserSubject(10001L), "fun.dice", ContextSet.EMPTY))
        assertTrue(service.removeParent(UserSubject(10001L), "vip"))
        assertEquals(Tristate.UNDEFINED, p.check(UserSubject(10001L), "fun.dice", ContextSet.EMPTY))
        p.stop()
    }
}
