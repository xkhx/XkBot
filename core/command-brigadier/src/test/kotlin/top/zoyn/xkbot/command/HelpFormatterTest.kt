package top.zoyn.xkbot.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.CommandSource

class HelpFormatterTest {

    private fun makeDispatcher(): CommandDispatcher<CommandSource> {
        val d = CommandDispatcher<CommandSource>()
        // /ping （可执行）
        d.root.addChild(
            LiteralArgumentBuilder.literal<CommandSource>("ping")
                .executes { Command.SINGLE_SUCCESS }
                .build()
        )
        // /ban <target> <duration> （叶子可执行）
        d.root.addChild(
            LiteralArgumentBuilder.literal<CommandSource>("ban")
                .then(
                    RequiredArgumentBuilder.argument<CommandSource, Int>("target", IntegerArgumentType.integer())
                        .then(
                            RequiredArgumentBuilder.argument<CommandSource, Int>("duration", IntegerArgumentType.integer())
                                .executes { Command.SINGLE_SUCCESS },
                        ),
                )
                .build()
        )
        return d
    }

    @Test
    fun listAllReturnsSortedNames() {
        val d = makeDispatcher()
        assertEquals(listOf("ban", "ping"), HelpFormatter.listAll(d))
    }

    @Test
    fun renderOverviewMarksExecutables() {
        val d = makeDispatcher()
        val text = HelpFormatter.renderOverview(d)
        assertTrue(text.contains("/ping [可执行]"), "ping 应标记为可执行: $text")
        assertTrue(text.contains("/ban\n") || text.endsWith("/ban"), "ban 顶层不可执行: $text")
    }

    @Test
    fun renderTreeMissingReturnsNull() {
        val d = makeDispatcher()
        assertNull(HelpFormatter.renderTree(d, "nope"))
    }

    @Test
    fun renderTreeShowsArgumentChildren() {
        val d = makeDispatcher()
        val tree = HelpFormatter.renderTree(d, "ban")!!
        assertTrue(tree.startsWith("/ban"), "首行应是 /ban: $tree")
        assertTrue(tree.contains("<target>"), "应列出 target 参数: $tree")
        assertTrue(tree.contains("<duration>"), "应列出 duration 参数: $tree")
        assertTrue(tree.contains("[可执行]"), "应有可执行叶子: $tree")
    }
}
