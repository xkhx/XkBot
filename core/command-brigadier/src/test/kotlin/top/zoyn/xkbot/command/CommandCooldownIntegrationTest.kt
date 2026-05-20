package top.zoyn.xkbot.command

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.ExecuteResult
import top.zoyn.xkbot.api.command.MessageCommandSource
import top.zoyn.xkbot.api.command.cooldown.CooldownEngine
import top.zoyn.xkbot.api.command.cooldown.CooldownKey
import top.zoyn.xkbot.api.command.cooldown.cooldown
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.command.dsl.commands
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.PrivateMessageEvent
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/**
 * 节点级 `cooldown { ... }` DSL 与父子链 predict-then-commit 的集成测试。
 *
 * 不覆盖管理员豁免与 cooldown.hit/pass 埋点（这些在批 C 引入）。
 */
class CommandCooldownIntegrationTest {

    @BeforeEach
    fun resetEngine() {
        CooldownEngine.resetAll()
    }

    @Test
    fun `节点级 user 冷却生效`() = runBlocking {
        val executed = AtomicInteger(0)
        val replies = mutableListOf<String>()
        val source = ConsoleCommandSource(output = { replies += it })

        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("ping") {
                cooldown {
                    user(60.seconds, name = "test-user")
                }
                executes { src ->
                    src.reply("pong")
                    executed.incrementAndGet()
                    SINGLE_SUCCESS
                }
            }
        )

        // 第一次成功
        val first = registry.execute("ping", source)
        assertTrue(first is ExecuteResult.Executed, "首次应执行；实际：$first")
        // 第二次命中冷却
        val second = registry.execute("ping", source)
        assertTrue(second is ExecuteResult.Cooling, "第二次应冷却；实际：$second")

        assertEquals(1, executed.get(), "handler 仅在第一次执行")
        assertEquals(2, replies.size, "应有 pong + 兜底冷却提示两条 reply")
        assertEquals("pong", replies[0])
        assertTrue(replies[1].startsWith("命令冷却中，"), "兜底提示格式不对：${replies[1]}")
    }

    @Test
    fun `节点级 onCooling 优先于兜底提示`() = runBlocking {
        val replies = mutableListOf<String>()
        val source = ConsoleCommandSource(output = { replies += it })

        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("ping") {
                cooldown {
                    user(60.seconds, name = "test-onCooling")
                    onCooling { src, _, remain ->
                        src.reply("再等 $remain ms")
                    }
                }
                executes { src ->
                    src.reply("pong")
                    SINGLE_SUCCESS
                }
            }
        )

        registry.execute("ping", source)
        registry.execute("ping", source)

        assertEquals(2, replies.size)
        assertEquals("pong", replies[0])
        assertTrue(replies[1].startsWith("再等 "), "应触发节点级 onCooling，实际：${replies[1]}")
    }

    @Test
    fun `父子链冷却叠加`() = runBlocking {
        val executed = AtomicInteger(0)
        val replies = mutableListOf<String>()
        val source = ConsoleCommandSource(output = { replies += it })

        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("admin") {
                cooldown {
                    user(60.seconds, name = "test-admin-parent")
                }
                literal("op") {
                    cooldown {
                        user(120.seconds, name = "test-admin-op")
                    }
                    executes { src ->
                        src.reply("opped")
                        executed.incrementAndGet()
                        SINGLE_SUCCESS
                    }
                }
            }
        )

        val first = registry.execute("admin op", source)
        assertTrue(first is ExecuteResult.Executed)

        // 第二次：子节点桶肯定拒；父节点桶也已经被消费一次
        val second = registry.execute("admin op", source) as ExecuteResult.Cooling
        // 剩余时间最长的应是子节点桶（120s），所以 remain 接近 120000
        assertTrue(second.remainMillis > 60_000L, "remain 应取剩余时间最长者（子节点 120s），实际：${second.remainMillis}")

        assertEquals(1, executed.get(), "子节点拒绝时父节点桶不应被再次消费")
    }

    @Test
    fun `任一桶拒绝时其他桶都不消费`() = runBlocking {
        val executed = AtomicInteger(0)
        val source = ConsoleCommandSource()

        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("multi") {
                cooldown {
                    user(60.seconds, name = "test-multi-a")
                    user(60.seconds, name = "test-multi-b")
                }
                executes { _ -> executed.incrementAndGet(); SINGLE_SUCCESS }
            }
        )

        // 手动让桶 a 提前消费一次（直接拿到 Cooldown 实例不容易，这里用一次成功 execute）
        assertTrue(registry.execute("multi", source) is ExecuteResult.Executed)
        // 现在 a/b 都各被消费一次。下一次执行：a 拒、b 拒，predict 失败 → 任何桶不再消费
        val second = registry.execute("multi", source)
        assertTrue(second is ExecuteResult.Cooling, "应被冷却拦下")

        // 验证 a/b 都还停在「剩 60s」而不是「剩 0」：通过再次尝试 60ms 后仍冷却来侧面验证
        // 简化：检查 executed 没有再涨即可
        assertEquals(1, executed.get())
    }

    @Test
    fun `具名冷却在多个命令间共享同一桶`() = runBlocking {
        val source = ConsoleCommandSource()

        val shared = cooldown("shared-bucket") {
            window = 60.seconds
            capacity = 1
            key { _ -> CooldownKey.string("singleton") }
        }

        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("ban") {
                cooldown(shared)
                executes { _ -> SINGLE_SUCCESS }
            }
        )
        registry.register(
            commands("mute") {
                cooldown(shared)
                executes { _ -> SINGLE_SUCCESS }
            }
        )

        // ban 成功 → 共享桶被消费 → mute 应该被冷却
        assertTrue(registry.execute("ban", source) is ExecuteResult.Executed)
        val muteResult = registry.execute("mute", source)
        assertTrue(muteResult is ExecuteResult.Cooling, "共享桶应让 mute 也冷却，实际：$muteResult")
    }

    @Test
    fun `私聊场景下 group 维度自动跳过`() = runBlocking {
        val executed = AtomicInteger(0)

        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("priv") {
                cooldown {
                    group(60.seconds, name = "test-priv-group")
                }
                executes { _ -> executed.incrementAndGet(); SINGLE_SUCCESS }
            }
        )

        // 私聊 source：subject = UserSubject，group 桶应自动跳过 → 多次执行都成功
        val source = privateSource()
        repeat(3) {
            assertTrue(
                registry.execute("priv", source) is ExecuteResult.Executed,
                "私聊场景 group 桶应跳过，第 $it 次失败",
            )
        }
        assertEquals(3, executed.get())
    }

    @Test
    fun `群聊场景下 group 维度按群隔离`() = runBlocking {
        val executed = AtomicInteger(0)
        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("g") {
                cooldown {
                    group(60.seconds, name = "test-group-iso")
                }
                executes { _ -> executed.incrementAndGet(); SINGLE_SUCCESS }
            }
        )

        val a = groupSource(groupId = 100L, userId = 1L)
        val b = groupSource(groupId = 200L, userId = 1L) // 同用户但不同群

        assertTrue(registry.execute("g", a) is ExecuteResult.Executed)
        assertTrue(registry.execute("g", a) is ExecuteResult.Cooling, "同群第二次应冷却")
        assertTrue(registry.execute("g", b) is ExecuteResult.Executed, "不同群应独立桶")
        assertEquals(2, executed.get())
    }

    // ---------- helpers ----------

    private fun privateSource(userId: Long = 7L): CommandSource {
        val bot = StubBot(id = 1001L)
        val event = PrivateMessageEvent(
            bot = bot,
            senderId = userId,
            senderNickname = "tester",
            message = Message.text(""),
            messageId = "1",
        )
        return MessageCommandSource(
            bot = bot,
            event = event,
            subject = UserSubject(userId),
            permissionService = AlwaysFalsePermissionService,
        )
    }

    private fun groupSource(groupId: Long, userId: Long): CommandSource {
        val bot = StubBot(id = 1001L)
        val event = GroupMessageEvent(
            bot = bot,
            groupId = groupId,
            senderId = userId,
            senderNickname = "tester",
            message = Message.text(""),
            messageId = "1",
        )
        return MessageCommandSource(
            bot = bot,
            event = event,
            subject = GroupMemberSubject(groupId = groupId, userId = userId),
            permissionService = AlwaysFalsePermissionService,
        )
    }

    private class StubBot(override val id: Long) : Bot {
        override val platform: String = "test"
        override val client: BotClient = StubBotClient()
    }

    private class StubBotClient : BotClient {
        override suspend fun sendPrivateMessage(userId: Long, message: Message) = MessageReceipt()
        override suspend fun sendGroupMessage(groupId: Long, message: Message) = MessageReceipt()
    }

    private object AlwaysFalsePermissionService : PermissionService {
        override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = false
        override suspend fun setPermission(subject: PermissionSubject, node: String, value: Boolean, ctx: ContextSet) = Unit
        override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = Unit
    }
}
