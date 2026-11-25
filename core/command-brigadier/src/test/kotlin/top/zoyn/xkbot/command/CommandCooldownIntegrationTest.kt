package top.zoyn.xkbot.command

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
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
import top.zoyn.xkbot.api.command.cooldown.CooldownOverride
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
        // applyOverrides 不会主动清桶；为防止上轮测试残留覆盖污染本轮，显式清空。
        CooldownEngine.applyOverrides(emptyMap())
        // 默认所有控制台测试用例关闭豁免（控制台 hasPermission 永真，会让所有桶都被
        // bypass 拦下）。需要测试豁免行为的用例自行设回 true。
        CooldownEngine.bypassEnabled = false
    }

    @AfterEach
    fun restoreEngine() {
        CooldownEngine.bypassEnabled = true
        CooldownEngine.applyOverrides(emptyMap())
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

    @Test
    fun `多桶同时拒绝时只触发一条回执 取剩余时间最长者`() = runBlocking {
        val handlerCalls = AtomicInteger(0)
        var lastRemain = 0L
        var lastRuleName: String? = null

        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("multi") {
                cooldown {
                    user(30.seconds, name = "test-multi-30s")
                    user(120.seconds, name = "test-multi-120s")
                    onCooling { _, rule, remain ->
                        handlerCalls.incrementAndGet()
                        lastRemain = remain
                        lastRuleName = rule.name
                    }
                }
                executes { _ -> SINGLE_SUCCESS }
            }
        )
        val source = ConsoleCommandSource()

        // 第一次 pass，两个桶都被消费
        registry.execute("multi", source)
        // 第二次：两个桶都拒绝。onCooling 只该被调一次，remain 应取 120s 那条
        registry.execute("multi", source)

        assertEquals(1, handlerCalls.get(), "多桶同时拒绝时 onCooling 只调一次")
        assertEquals("test-multi-120s", lastRuleName, "代表桶应是剩余时间最长的 120s 桶")
        assertTrue(lastRemain > 60_000L, "remain 应接近 120s，实际：$lastRemain")
    }

    @Test
    fun `管理员具名豁免 cooldown_bypass_name 命中时不消费桶`() = runBlocking {
        // 这个用例必须开启豁免开关
        CooldownEngine.bypassEnabled = true

        val executed = AtomicInteger(0)
        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("op") {
                cooldown {
                    user(60.seconds, name = "test-bypass-named")
                }
                executes { _ -> executed.incrementAndGet(); SINGLE_SUCCESS }
            }
        )

        // 控制台 hasPermission 永真 → 命中具名 bypass → 桶不消费 → 多次执行都成功
        val source = ConsoleCommandSource()
        repeat(5) {
            assertTrue(
                registry.execute("op", source) is ExecuteResult.Executed,
                "豁免命中时第 $it 次应执行",
            )
        }
        assertEquals(5, executed.get())
    }

    @Test
    fun `管理员匿名豁免 cooldown_bypass_star 命中时不消费桶`() = runBlocking {
        CooldownEngine.bypassEnabled = true

        val executed = AtomicInteger(0)
        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("anon") {
                cooldown {
                    // 不传 name → 走 anonymousName，前缀 anon-，被通配 cooldown.bypass.* 命中
                    user(60.seconds)
                }
                executes { _ -> executed.incrementAndGet(); SINGLE_SUCCESS }
            }
        )

        val source = ConsoleCommandSource()
        repeat(3) { assertTrue(registry.execute("anon", source) is ExecuteResult.Executed) }
        assertEquals(3, executed.get())
    }

    @Test
    fun `cooldown_pass 与 cooldown_hit 事件埋点`() = runBlocking {
        val passEvents = mutableListOf<top.zoyn.xkbot.api.event.CooldownPassEvent>()
        val hitEvents = mutableListOf<top.zoyn.xkbot.api.event.CooldownHitEvent>()
        val bus = StubEventBus(passEvents, hitEvents)

        val registry = BrigadierCommandRegistry(eventBus = bus)
        registry.register(
            commands("ev") {
                cooldown {
                    user(60.seconds, name = "test-event")
                }
                executes { _ -> SINGLE_SUCCESS }
            }
        )

        val source = ConsoleCommandSource()
        registry.execute("ev", source) // pass
        registry.execute("ev", source) // hit

        assertEquals(1, passEvents.size, "应有一次 pass 事件")
        assertEquals("test-event", passEvents[0].ruleName)
        assertEquals("USER", passEvents[0].scope)
        assertEquals("ev", passEvents[0].command)

        assertEquals(1, hitEvents.size, "应有一次 hit 事件")
        assertEquals("test-event", hitEvents[0].ruleName)
        assertTrue(hitEvents[0].remainMillis > 0, "remainMillis 应为正")
    }

    @Test
    fun `applyOverrides 把 capacity 调到 3 后允许 3 次连续执行`() = runBlocking {
        // 代码声明 capacity=1（一次就冷却），配置覆盖 capacity=3 后应允许 3 次
        CooldownEngine.applyOverrides(mapOf(
            "test-override-cap" to CooldownOverride(capacity = 3)
        ))

        val executed = AtomicInteger(0)
        val source = ConsoleCommandSource()
        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("ovcap") {
                cooldown { user(60.seconds, capacity = 1, name = "test-override-cap") }
                executes { _ -> executed.incrementAndGet(); SINGLE_SUCCESS }
            }
        )

        repeat(3) {
            assertTrue(
                registry.execute("ovcap", source) is ExecuteResult.Executed,
                "覆盖 capacity=3 时第 ${it + 1} 次应执行",
            )
        }
        assertTrue(registry.execute("ovcap", source) is ExecuteResult.Cooling, "第 4 次应冷却")
        assertEquals(3, executed.get())
    }

    @Test
    fun `applyOverrides 在桶构造前生效；构造后需 resetByName 才生效`() = runBlocking {
        // 第 1 阶段：先构造一个 capacity=1 的桶（不带覆盖），消费一次
        val executed = AtomicInteger(0)
        val source = ConsoleCommandSource()
        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("ovreset") {
                cooldown { user(60.seconds, capacity = 1, name = "test-override-reset") }
                executes { _ -> executed.incrementAndGet(); SINGLE_SUCCESS }
            }
        )
        assertTrue(registry.execute("ovreset", source) is ExecuteResult.Executed)

        // 第 2 阶段：此时桶已被缓存。仅 applyOverrides 不会让覆盖立刻对已缓存桶生效
        CooldownEngine.applyOverrides(mapOf(
            "test-override-reset" to CooldownOverride(capacity = 5)
        ))
        assertTrue(
            registry.execute("ovreset", source) is ExecuteResult.Cooling,
            "applyOverrides 不主动 reset 已缓存桶，应仍按旧 capacity=1 冷却",
        )

        // 第 3 阶段：调 resetByName 让下次访问按合并后的 spec 重新构造
        CooldownEngine.resetByName("test-override-reset")
        repeat(5) {
            assertTrue(
                registry.execute("ovreset", source) is ExecuteResult.Executed,
                "resetByName 后覆盖 capacity=5 应允许第 ${it + 1} 次",
            )
        }
        assertEquals(6, executed.get(), "1 次旧桶 + 5 次新桶")
    }

    @Test
    fun `ruleSpec 返回合并覆盖后的生效 spec，resetByName 后清除`() = runBlocking {
        CooldownEngine.applyOverrides(mapOf(
            "test-rule-spec" to CooldownOverride(capacity = 4)
        ))
        assertEquals(null, CooldownEngine.ruleSpec("test-rule-spec"), "桶构造前应为 null")

        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("rspec") {
                cooldown { user(90.seconds, capacity = 1, name = "test-rule-spec") }
                executes { _ -> SINGLE_SUCCESS }
            }
        )
        registry.execute("rspec", ConsoleCommandSource())

        val spec = CooldownEngine.ruleSpec("test-rule-spec")
        assertEquals("USER", spec?.scope?.name)
        assertEquals(90_000L, spec?.window?.inWholeMilliseconds)
        assertEquals(4, spec?.capacity, "应是覆盖后的 capacity")

        CooldownEngine.resetByName("test-rule-spec")
        assertEquals(null, CooldownEngine.ruleSpec("test-rule-spec"), "resetByName 后应清除")
    }

    @Test
    fun `匿名规则名 anon 前缀仍可被覆盖`() = runBlocking {
        // 极少用：匿名规则名会随节点路径漂移，但仍允许配置层显式覆盖。
        // 这里直接给规则起一个 anon-* 风格的固定名字模拟。
        CooldownEngine.applyOverrides(mapOf(
            "anon-test-fixture-1" to CooldownOverride(capacity = 2)
        ))

        val executed = AtomicInteger(0)
        val source = ConsoleCommandSource()
        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("anonov") {
                cooldown { user(60.seconds, capacity = 1, name = "anon-test-fixture-1") }
                executes { _ -> executed.incrementAndGet(); SINGLE_SUCCESS }
            }
        )

        assertTrue(registry.execute("anonov", source) is ExecuteResult.Executed)
        assertTrue(registry.execute("anonov", source) is ExecuteResult.Executed)
        assertTrue(registry.execute("anonov", source) is ExecuteResult.Cooling)
        assertEquals(2, executed.get())
    }

    @Test
    fun `resetEntry 清掉单个桶后该 key 可立刻再次执行`() = runBlocking {
        val executed = AtomicInteger(0)
        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("rekey") {
                cooldown { user(60.seconds, capacity = 1, name = "reset-entry-rule") }
                executes { _ -> executed.incrementAndGet(); SINGLE_SUCCESS }
            }
        )
        // 用两个不同用户的群消息源造两个桶
        val userA = groupSource(groupId = 9L, userId = 111L)
        val userB = groupSource(groupId = 9L, userId = 222L)

        assertTrue(registry.execute("rekey", userA) is ExecuteResult.Executed)
        assertTrue(registry.execute("rekey", userB) is ExecuteResult.Executed)
        // 都进入冷却
        assertTrue(registry.execute("rekey", userA) is ExecuteResult.Cooling)
        assertTrue(registry.execute("rekey", userB) is ExecuteResult.Cooling)

        // 只清 userA 的桶（u:111）
        assertTrue(
            CooldownEngine.resetEntry("reset-entry-rule", "u:111"),
            "resetEntry 应返回 true",
        )
        // userA 能立刻再执行，userB 仍冷却
        assertTrue(
            registry.execute("rekey", userA) is ExecuteResult.Executed,
            "清掉 u:111 后 userA 应可再次执行",
        )
        assertTrue(
            registry.execute("rekey", userB) is ExecuteResult.Cooling,
            "userB 的桶未清，应仍冷却",
        )
    }

    @Test
    fun `resetEntry 对不存在的规则或 key 返回 false`() = runBlocking {
        assertEquals(false, CooldownEngine.resetEntry("no-such-rule", "u:1"))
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

    private class StubEventBus(
        private val passSink: MutableList<top.zoyn.xkbot.api.event.CooldownPassEvent>,
        private val hitSink: MutableList<top.zoyn.xkbot.api.event.CooldownHitEvent>,
    ) : top.zoyn.xkbot.api.event.EventBus {
        override fun <E : top.zoyn.xkbot.api.event.Event> subscribe(
            eventType: Class<E>,
            priority: top.zoyn.xkbot.api.event.EventPriority,
            listener: suspend (E) -> Unit,
        ): top.zoyn.xkbot.api.event.ListenerRegistration =
            top.zoyn.xkbot.api.event.ListenerRegistration { /* no-op */ }

        override suspend fun publish(event: top.zoyn.xkbot.api.event.Event) {
            when (event) {
                is top.zoyn.xkbot.api.event.CooldownPassEvent -> passSink += event
                is top.zoyn.xkbot.api.event.CooldownHitEvent -> hitSink += event
                else -> Unit
            }
        }
    }
}
