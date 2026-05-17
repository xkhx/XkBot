package top.zoyn.xkbot.console

import com.mojang.brigadier.Command
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.command.BrigadierCommandRegistry
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger

class ConsoleCommandReaderTest {

    @Test
    fun executesEachLineThroughDispatcher() {
        val registry = BrigadierCommandRegistry()
        val invocations = AtomicInteger(0)
        val node = LiteralArgumentBuilder.literal<CommandSource>("hello")
            .executes {
                invocations.incrementAndGet()
                Command.SINGLE_SUCCESS
            }
            .build()
        registry.register(node)

        val input = "hello\nhello\nhello\n".toByteArray(StandardCharsets.UTF_8)
        val captured = StringBuilder()
        val reader = ConsoleCommandReader(
            registry = registry,
            input = ByteArrayInputStream(input),
            output = { captured.appendLine(it) },
        )

        reader.start()
        // 等后台线程跑完所有输入
        Thread.sleep(200)
        reader.stop()
        assertEquals(3, invocations.get())
    }

    @Test
    fun unknownCommandWritesParseError() {
        val registry = BrigadierCommandRegistry()
        val input = "unknownCmd\n".toByteArray(StandardCharsets.UTF_8)
        val captured = StringBuilder()
        val reader = ConsoleCommandReader(
            registry = registry,
            input = ByteArrayInputStream(input),
            output = { captured.appendLine(it) },
        )
        reader.start()
        Thread.sleep(200)
        reader.stop()
        // Brigadier 默认错误信息提到 "Unknown command"
        val text = captured.toString()
        assertTrue(text.contains("命令解析失败") || text.contains("Unknown"), "应输出解析错误: $text")
    }

    @Test
    fun stopCommandTriggersExitCallback() {
        val registry = BrigadierCommandRegistry()
        val input = "stop\n".toByteArray(StandardCharsets.UTF_8)
        val captured = StringBuilder()
        var exited = false
        val reader = ConsoleCommandReader(
            registry = registry,
            input = ByteArrayInputStream(input),
            output = { captured.appendLine(it) },
            onExitRequested = { exited = true },
        )
        reader.start()
        Thread.sleep(200)
        reader.stop()
        assertTrue(exited, "stop 应该触发 onExitRequested")
        assertTrue(captured.toString().contains("正在关停"), "应有关停提示: $captured")
    }
}
