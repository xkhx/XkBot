package top.zoyn.xkbot.command

import com.mojang.brigadier.arguments.StringArgumentType
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.command.dsl.commands

/**
 * 验证 flag 在 payload 任意位置都能正确提取，对齐 docs/command-system.md §Flag 的承诺。
 *
 * 通过 [BrigadierCommandRegistry.execute] 公共入口间接测 [BrigadierCommandRegistry.extractFlags]：
 * 注册一条带 flag 的命令，执行各种 payload，从 source.flags 读出提取结果。
 */
class FlagExtractionTest {

    private fun newRegistryWithDrawCommand(captured: MutableMap<String, String>): BrigadierCommandRegistry {
        val registry = BrigadierCommandRegistry()
        val node = commands("draw") {
            flag("size", "图片尺寸")
            booleanFlag("hd", "高清模式")
            argument("prompt", StringArgumentType.greedyString()) {
                executes { ctx ->
                    // 把当前 source.flags 镜像到外部 map，方便断言
                    captured.clear()
                    captured.putAll(ctx.source.flags)
                    SINGLE_SUCCESS
                }
            }
        }
        registry.register(node)
        return registry
    }

    @Test
    fun flagAtEnd() = runBlocking {
        val flags = mutableMapOf<String, String>()
        val r = newRegistryWithDrawCommand(flags)
        r.execute("draw 一只猫 -size 1024x1024", ConsoleCommandSource())
        assertEquals("1024x1024", flags["size"], "末尾的 -size 应被提取")
    }

    @Test
    fun flagInMiddle() = runBlocking {
        val flags = mutableMapOf<String, String>()
        val r = newRegistryWithDrawCommand(flags)
        r.execute("draw 一只 -size 1024x1024 猫", ConsoleCommandSource())
        assertEquals("1024x1024", flags["size"], "中间的 -size 应被提取（任意位置）")
    }

    @Test
    fun flagAtStart() = runBlocking {
        val flags = mutableMapOf<String, String>()
        val r = newRegistryWithDrawCommand(flags)
        r.execute("draw -size 1024x1024 一只猫", ConsoleCommandSource())
        assertEquals("1024x1024", flags["size"], "开头的 -size 应被提取")
    }

    @Test
    fun multipleFlagsMixed() = runBlocking {
        val flags = mutableMapOf<String, String>()
        val r = newRegistryWithDrawCommand(flags)
        r.execute("draw -hd 一只 -size 1024 猫", ConsoleCommandSource())
        assertEquals("1024", flags["size"])
        assertEquals("true", flags["hd"], "boolean flag 应标 true")
    }

    @Test
    fun undeclaredDashTokenIsNotConsumedAsFlag() = runBlocking {
        val flags = mutableMapOf<String, String>()
        val r = newRegistryWithDrawCommand(flags)
        // -5 不是已声明的 flag，应保留为普通 token，不被误吞
        r.execute("draw 一只 -5 岁的猫", ConsoleCommandSource())
        assertNull(flags["5"], "未声明的 -5 不应被当成 flag")
        assertNull(flags["size"], "本次未提供 size flag")
        assertTrue(flags.isEmpty(), "应没有任何 flag 被提取，实际：$flags")
    }

    @Test
    fun flagBeforeAnotherFlagDoesNotEatIt() = runBlocking {
        val flags = mutableMapOf<String, String>()
        val r = newRegistryWithDrawCommand(flags)
        // 用户笔误：-size 后面紧跟另一个 flag。预期 -size 不消费 -hd 作为值，
        // 而是当成普通 token 保留（看起来仍然是 flag-like 但语义错乱时不强吞）
        r.execute("draw -size -hd 猫", ConsoleCommandSource())
        // hd 应被识别为 boolean flag
        assertEquals("true", flags["hd"])
        // size 因为后面紧跟另一个声明 flag，没有合法值 → 不消费
        assertNull(flags["size"], "size 后跟另一个 flag 时不应消费")
    }
}
