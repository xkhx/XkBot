package top.zoyn.xkbot.image

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import top.zoyn.xkbot.api.command.MenuEntry
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * 一次性渲染当前菜单视觉样本，输出到固定目录方便人工查看。
 *
 * 不做断言；不参与 CI。开发期手动跑：
 *   ./gradlew :core:image-render:test --tests "*ManualSamplePreview*"
 * 产物在 build/preview-menu/ 下。
 */
class ManualSamplePreviewTest {

    @Test
    fun renderSamples(@TempDir tmp: Path) = runBlocking {
        val outDir = Path.of("build/preview-menu").toAbsolutePath().also { Files.createDirectories(it) }
        ImageRenderer(tmp).use { renderer ->
            val menu = TavoloMenuRenderer(renderer, subtitle = "前缀 / 或 #")

            // 1. 总览：含 flag 的命令 + 无 flag 的命令
            val overview = menu.renderOverview(
                title = "命令菜单",
                entries = listOf(
                    MenuEntry(
                        command = "draw",
                        aliases = listOf("画图"),
                        description = "生成 AI 绘图",
                        flags = listOf("[-size <尺寸>]", "[-hd]"),
                    ),
                    MenuEntry("help", listOf("帮助"), "查看可用命令", emptyList()),
                    MenuEntry("status", emptyList(), "查看 bot 状态", emptyList()),
                ),
            )!!
            Files.copy(Path.of(overview.file), outDir.resolve("01-overview.png"), StandardCopyOption.REPLACE_EXISTING)

            // 2. 子命令树：含顶层 flag 汇总 + 子节点 flag 行尾展示
            val tree = menu.renderTree(
                title = "/draw",
                treeText = """
                    ── /draw 命令菜单 ──
                      flags: -size <尺寸>, -hd
                    ╰─ <prompt>
                """.trimIndent(),
            )!!
            Files.copy(Path.of(tree.file), outDir.resolve("02-tree-with-flags.png"), StandardCopyOption.REPLACE_EXISTING)

            // 3. 子命令树：多个子命令 + 描述 + 行尾 flag
            val tree2 = menu.renderTree(
                title = "/xi",
                treeText = """
                    ── /xi 命令菜单 ──
                    ├─ group ... — 群管理
                    ├─ allow <target> — 允许某用户 [-g <群号>] [-f]
                    ╰─ deny <target> — 屏蔽某用户
                """.trimIndent(),
            )!!
            Files.copy(Path.of(tree2.file), outDir.resolve("03-tree-multi.png"), StandardCopyOption.REPLACE_EXISTING)

            // 4. 新版子菜单（结构化卡片）：对比 02/03 的"代码块"风格
            val newDraw = renderer.renderToImageSegment(
                namePrefix = "preview-newdraw",
                content = MenuCard.commandTree(
                    title = "/draw",
                    subtitle = "AI 绘图",
                    flags = listOf(
                        MenuCard.FlagOption("size", "<尺寸>", "图片尺寸，如 1024x1024 / auto"),
                        MenuCard.FlagOption("hd", null, "高清模式"),
                    ),
                    items = listOf(
                        MenuCard.CommandTreeItem(
                            label = "<prompt>",
                            description = "绘图提示词，支持图文混合输入",
                        ),
                    ),
                ),
            )
            Files.copy(Path.of(newDraw.file), outDir.resolve("04-new-draw.png"), StandardCopyOption.REPLACE_EXISTING)

            // 5. 新版子菜单：多子命令 + 子命令各自有 flag + 别名
            val newXi = renderer.renderToImageSegment(
                namePrefix = "preview-newxi",
                content = MenuCard.commandTree(
                    title = "/xi",
                    subtitle = "群管理命令",
                    flags = listOf(
                        MenuCard.FlagOption("g", "<群号>", "目标群号；省略时取当前群"),
                        MenuCard.FlagOption("f", null, "强制执行"),
                    ),
                    items = listOf(
                        MenuCard.CommandTreeItem(
                            label = "group ...",
                            description = "群管理子命令",
                        ),
                        MenuCard.CommandTreeItem(
                            label = "allow <target>",
                            aliases = listOf("a"),
                            description = "允许某用户使用",
                            flags = listOf(MenuCard.FlagOption("note", "<备注>", "")),
                        ),
                        MenuCard.CommandTreeItem(
                            label = "deny <target>",
                            description = "屏蔽某用户",
                        ),
                    ),
                ),
            )
            Files.copy(Path.of(newXi.file), outDir.resolve("05-new-xi.png"), StandardCopyOption.REPLACE_EXISTING)

            // 6. 新版子菜单：无全局 flag 的命令（只有子命令区）
            val newPlugin = renderer.renderToImageSegment(
                namePrefix = "preview-newplugin",
                content = MenuCard.commandTree(
                    title = "/plugin",
                    subtitle = "插件管理",
                    flags = emptyList(),
                    items = listOf(
                        MenuCard.CommandTreeItem(
                            label = "list",
                            description = "列出所有已加载插件",
                        ),
                        MenuCard.CommandTreeItem(
                            label = "load <id>",
                            description = "加载指定插件",
                        ),
                        MenuCard.CommandTreeItem(
                            label = "unload <id>",
                            description = "卸载指定插件",
                        ),
                        MenuCard.CommandTreeItem(
                            label = "reload <id>",
                            aliases = listOf("r"),
                            description = "重载指定插件",
                        ),
                    ),
                ),
            )
            Files.copy(Path.of(newPlugin.file), outDir.resolve("06-new-plugin.png"), StandardCopyOption.REPLACE_EXISTING)

            println("[ManualSamplePreviewTest] 产物落到 ${outDir.toAbsolutePath()}")
        }
    }
}
