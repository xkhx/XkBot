package top.zoyn.xkbot.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry
import top.zoyn.xkbot.api.command.dsl.FlagDef
import top.zoyn.xkbot.api.command.dsl.FlagRegistry

class HelpFormatterTest {

    @AfterEach
    fun tearDown() {
        // 共享单例 registry：每个测试自己注册的状态测试间隔离
        FlagRegistry  // touch
    }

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
    fun renderOverviewShowsDescriptions() {
        CommandDescriptionRegistry.register("ping", "测试延迟")
        try {
            val d = makeDispatcher()
            val text = HelpFormatter.renderOverview(d)
            assertTrue(text.contains("/ping — 测试延迟"), "ping 应显示描述: $text")
            assertTrue(text.contains("/ban"), "ban 应列出: $text")
        } finally {
            CommandDescriptionRegistry.unregister("ping")
        }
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
    }

    @Test
    fun renderOverviewShowsFlags() {
        // 给 /ban 注册 flag：带值 -duration 与 boolean -force
        val d = makeDispatcher()
        val banNode = d.root.children.first { it.name == "ban" }
        FlagRegistry.register(
            banNode,
            listOf(
                FlagDef("duration", "持续秒数", hasValue = true),
                FlagDef("force", "强制执行", hasValue = false),
            ),
        )
        try {
            val text = HelpFormatter.renderOverview(d)
            assertTrue(text.contains("[-duration <持续秒数>]"), "总览应显示带值 flag: $text")
            assertTrue(text.contains("[-force]"), "总览应显示 boolean flag: $text")
        } finally {
            FlagRegistry.clear(banNode)
        }
    }

    @Test
    fun overviewEntriesIncludesFlags() = runBlocking {
        val d = makeDispatcher()
        val banNode = d.root.children.first { it.name == "ban" }
        FlagRegistry.register(banNode, listOf(FlagDef("force", "强制执行", hasValue = false)))
        try {
            val entries = HelpFormatter.overviewEntries(d, ConsoleCommandSource())
            val ban = entries.first { it.command == "ban" }
            assertEquals(listOf("[-force]"), ban.flags, "MenuEntry.flags 应包含格式化后的 boolean flag")
            val ping = entries.first { it.command == "ping" }
            assertTrue(ping.flags.isEmpty(), "无 flag 的命令 entry.flags 应为空")
        } finally {
            FlagRegistry.clear(banNode)
        }
    }
}
