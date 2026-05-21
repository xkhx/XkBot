package top.zoyn.xkbot.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.tree.LiteralCommandNode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.Bot
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.ExecuteResult
import top.zoyn.xkbot.api.command.cooldown.CooldownEngine
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.command.dsl.commands
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.GroupMessageEvent
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.core.bus.SharedFlowEventBus
import java.util.concurrent.atomic.AtomicInteger

/**
 * 性能基准测试: 命令派发、事件分发吞吐量。
 *
 * 不是严格的 JMH benchmark，但能给出数量级参考。
 * 输出格式: `[BENCH] <name>: <ops> ops in <ms> ms = <ops/s> ops/s`
 */
class PerformanceBenchmarkTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var registry: BrigadierCommandRegistry
    private lateinit var eventBus: SharedFlowEventBus
    private val source = ConsoleCommandSource(::println)

    @BeforeEach
    fun setup() {
        CooldownEngine.resetAll()
        CooldownEngine.bypassEnabled = false
        eventBus = SharedFlowEventBus(scope)
        registry = BrigadierCommandRegistry(eventBus = eventBus)

        // 注册 10 个命令
        repeat(10) { i ->
            val node = commands("bench$i") {
                executes { SINGLE_SUCCESS }
            }
            registry.register(node)
        }
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `命令派发吞吐量`() = runBlocking {
        // 预热
        repeat(1000) { registry.execute("bench0", source) }

        val iterations = 50_000
        val start = System.nanoTime()
        repeat(iterations) { i ->
            registry.execute("bench${i % 10}", source)
        }
        val elapsed = (System.nanoTime() - start) / 1_000_000.0
        val opsPerSec = (iterations / elapsed * 1000).toLong()
        println("[BENCH] 命令派发: $iterations ops in ${"%.1f".format(elapsed)} ms = $opsPerSec ops/s")
    }

    @Test
    fun `事件分发吞吐量（10 个监听器）`() = runBlocking {
        val counter = AtomicInteger()
        // 注册 10 个监听器
        repeat(10) {
            eventBus.subscribe(GroupMessageEvent::class.java) { counter.incrementAndGet() }
        }

        val event = GroupMessageEvent(
            bot = DummyBot,
            groupId = 123456L,
            senderId = 654321L,
            senderNickname = "test",
            message = Message.text("hello"),
            messageId = "msg-1",
        )

        // 预热
        repeat(1000) { eventBus.publish(event) }
        counter.set(0)

        val iterations = 50_000
        val start = System.nanoTime()
        repeat(iterations) { eventBus.publish(event) }
        val elapsed = (System.nanoTime() - start) / 1_000_000.0
        val opsPerSec = (iterations / elapsed * 1000).toLong()
        println("[BENCH] 事件分发(10 listeners): $iterations ops in ${"%.1f".format(elapsed)} ms = $opsPerSec ops/s")
        println("[BENCH]   总触发次数: ${counter.get()} (期望 ${iterations * 10})")
    }

    @Test
    fun `命令派发吞吐量（带冷却）`() = runBlocking {
        val node = commands("coolbench") {
            cooldown {
                user(kotlin.time.Duration.Companion.parse("1ms"))
            }
            executes { SINGLE_SUCCESS }
        }
        registry.register(node)

        // 预热
        repeat(100) { registry.execute("coolbench", source) }

        val iterations = 50_000
        val start = System.nanoTime()
        repeat(iterations) { registry.execute("coolbench", source) }
        val elapsed = (System.nanoTime() - start) / 1_000_000.0
        val opsPerSec = (iterations / elapsed * 1000).toLong()
        println("[BENCH] 命令派发(带冷却): $iterations ops in ${"%.1f".format(elapsed)} ms = $opsPerSec ops/s")
    }

    private object DummyBot : Bot {
        override val id: Long = 999L
        override val platform: String = "bench"
        override val client: BotClient = object : BotClient {
            override suspend fun sendPrivateMessage(userId: Long, message: Message) = MessageReceipt()
            override suspend fun sendGroupMessage(groupId: Long, message: Message) = MessageReceipt()
        }
    }
}
