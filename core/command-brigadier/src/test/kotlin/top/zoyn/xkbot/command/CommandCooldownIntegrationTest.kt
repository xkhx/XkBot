package top.zoyn.xkbot.command

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.cooldown.CooldownAcquireResult
import top.zoyn.xkbot.api.command.cooldown.CooldownKey
import top.zoyn.xkbot.api.command.cooldown.cooldown
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.command.dsl.commands
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/**
 * 验证命令 DSL 与 [top.zoyn.xkbot.api.command.cooldown.Cooldown] 的衔接：
 * - 不命中冷却：handler 正常被调用。
 * - 命中冷却 + 用户 onCooling：handler 不调，executes 返回 0；用户 reply 出现一次。
 * - 命中冷却 + 没有 onCooling：DSL 兜底输出默认提示。
 */
class CommandCooldownIntegrationTest {

    @Test
    fun `第二次执行命中冷却 走 onCooling 跳过 handler`() {
        val executed = AtomicInteger(0)
        var coolingCalls = 0
        val replies = mutableListOf<String>()

        val cd = cooldown("test-onCooling") {
            window = 60.seconds
            capacity = 1
            key { CooldownKey.string("k") }
            onCooling { src, remain ->
                coolingCalls++
                src.reply("再等 $remain ms")
            }
        }

        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("ping") {
                executes(cooldown = cd) { src ->
                    runBlocking { src.reply("pong") }
                    executed.incrementAndGet()
                    SINGLE_SUCCESS
                }
            }
        )

        val source = ConsoleCommandSource(output = { replies += it })

        // 第一次成功
        assertEquals(SINGLE_SUCCESS, registry.dispatcher().execute("ping", source))
        // 第二次命中冷却
        assertEquals(0, registry.dispatcher().execute("ping", source))

        assertEquals(1, executed.get(), "handler 仅在第一次执行")
        assertEquals(1, coolingCalls, "onCooling 应被调用一次")
        assertEquals(2, replies.size, "应该有 pong + 再等 N ms 两条 reply")
        assertEquals("pong", replies[0])
        assertTrue(replies[1].startsWith("再等 "), "第二条应该是 onCooling 的输出，实际：${replies[1]}")
    }

    @Test
    fun `没有 onCooling 时 DSL 兜底默认提示`() {
        val replies = mutableListOf<String>()
        val cd = cooldown("test-fallback") {
            window = 60.seconds
            capacity = 1
            key { CooldownKey.string("k") }
            // 不设置 onCooling
        }

        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("ping") {
                executes(cooldown = cd) { src ->
                    runBlocking { src.reply("pong") }
                    SINGLE_SUCCESS
                }
            }
        )

        val source = ConsoleCommandSource(output = { replies += it })
        registry.dispatcher().execute("ping", source)
        registry.dispatcher().execute("ping", source)

        assertEquals(2, replies.size)
        assertEquals("pong", replies[0])
        assertTrue(
            replies[1].startsWith("命令冷却中，") && replies[1].endsWith(" ms 后再试"),
            "DSL 默认提示格式不符，实际：${replies[1]}",
        )
    }
}
