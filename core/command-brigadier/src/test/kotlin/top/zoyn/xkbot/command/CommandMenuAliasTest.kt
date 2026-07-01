package top.zoyn.xkbot.command

import com.mojang.brigadier.arguments.LongArgumentType
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.dsl.SINGLE_SUCCESS
import top.zoyn.xkbot.api.command.dsl.commands

class CommandMenuAliasTest {

    @Test
    fun `subcommand aliases are merged instead of shown as separate menu entries`() = runBlocking {
        val registry = BrigadierCommandRegistry()
        registry.register(
            commands("xc") {
                literal("wl") {
                    literal("add") {
                        argument("groupId", LongArgumentType.longArg()) { executes { SINGLE_SUCCESS } }
                    }
                    literal("list") { executes { SINGLE_SUCCESS } }
                    literal("remove", aliases = listOf("rm", "del")) {
                        argument("groupId", LongArgumentType.longArg()) { executes { SINGLE_SUCCESS } }
                    }
                }
            }
        )
        val replies = mutableListOf<String>()
        val source = ConsoleCommandSource { replies += it }

        registry.execute("xc wl", source)

        val menu = replies.single()
        assertTrue(menu.contains("── /xc wl 命令菜单 ──"), menu)
        assertTrue(menu.contains("remove (del, rm) <groupId>"), menu)
        assertFalse(menu.contains("├─ del <groupId>"), menu)
        assertFalse(menu.contains("╰─ del <groupId>"), menu)
        assertFalse(menu.contains("├─ rm <groupId>"), menu)
        assertFalse(menu.contains("╰─ rm <groupId>"), menu)
    }
}
