package top.zoyn.xkbot.image

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import top.zoyn.xkbot.api.command.MenuEntry
import java.nio.file.Files
import java.nio.file.Path

/**
 * TavoloMenuRenderer 端到端验证：命令总览 / 子命令树渲染成有效 PNG 文件。
 */
class TavoloMenuRendererTest {

    private val PNG_MAGIC = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    @Test
    fun `渲染命令总览产出有效 PNG`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val menu = TavoloMenuRenderer(renderer, subtitle = "前缀 / 或 #")
            val seg = menu.renderOverview(
                title = "命令菜单",
                entries = listOf(
                    MenuEntry("help", listOf("帮助"), "查看可用命令列表"),
                    MenuEntry("draw", listOf("画图"), "生成AI绘图"),
                    MenuEntry("status", emptyList(), null),
                ),
            )
            assertNotNull(seg, "总览渲染应返回 Image 段")
            val file = Path.of(seg!!.file)
            assertTrue(Files.exists(file), "渲染产物应存在")
            assertPngMagic(Files.readAllBytes(file))
        }
    }

    @Test
    fun `渲染子命令树产出有效 PNG`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val menu = TavoloMenuRenderer(renderer)
            val seg = menu.renderTree(
                title = "/draw",
                treeText = "/draw\n  <prompt>\n  -size <值>",
            )
            assertNotNull(seg, "子树渲染应返回 Image 段")
            assertPngMagic(Files.readAllBytes(Path.of(seg!!.file)))
        }
    }

    @Test
    fun `相同输入命中缓存复用同一文件`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val menu = TavoloMenuRenderer(renderer, subtitle = "前缀 / 或 #")
            val entries = listOf(
                MenuEntry("help", listOf("帮助"), "查看可用命令列表"),
                MenuEntry("draw", listOf("画图"), "生成AI绘图"),
            )
            val first = menu.renderOverview("命令菜单", entries)
            val second = menu.renderOverview("命令菜单", entries)
            assertNotNull(first); assertNotNull(second)
            // 同输入 → 同 hash → 同一个文件，不新建
            assertTrue(first!!.file == second!!.file, "相同输入应复用同一文件")
            // 输出目录里只有一张 menu-*.png，没有重复堆积
            val menuFiles = Files.list(tmp).use { paths ->
                paths.filter { it.fileName.toString().startsWith("menu-") && it.toString().endsWith(".png") }.count()
            }
            assertTrue(menuFiles == 1L, "应只有 1 个总览文件，实际 $menuFiles")
        }
    }

    @Test
    fun `输入变化时落到不同文件`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val menu = TavoloMenuRenderer(renderer)
            val a = menu.renderOverview("菜单", listOf(MenuEntry("help")))
            val b = menu.renderOverview("菜单", listOf(MenuEntry("help"), MenuEntry("draw")))
            assertNotNull(a); assertNotNull(b)
            assertTrue(a!!.file != b!!.file, "条目变化应生成新文件")
        }
    }

    @Test
    fun `总览内容变化时旧图被清理只保留最新一张`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val menu = TavoloMenuRenderer(renderer)
            val a = menu.renderOverview("菜单", listOf(MenuEntry("help")))
            val b = menu.renderOverview("菜单", listOf(MenuEntry("help"), MenuEntry("draw")))
            val c = menu.renderOverview("菜单", listOf(MenuEntry("help"), MenuEntry("draw"), MenuEntry("status")))
            assertNotNull(a); assertNotNull(b); assertNotNull(c)
            // 三次内容都不同 → 三次 hash 都不同 → 但每次都清理同 prefix 旧图
            // 最终目录里只剩最新那张
            val menuFiles = Files.list(tmp).use { paths ->
                paths.filter { it.fileName.toString().startsWith("menu-") && it.toString().endsWith(".png") }.toList()
            }
            assertTrue(menuFiles.size == 1, "应只有 1 个总览文件，实际 ${menuFiles.size}: $menuFiles")
            assertTrue(menuFiles[0].toString() == c!!.file, "保留的应是最后渲染的那张")
        }
    }

    @Test
    fun `不同命令的子树各保留一张互不覆盖`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val menu = TavoloMenuRenderer(renderer)
            // 渲染 /draw 子树两次（内容不同），再渲染 /help 子树一次
            val draw1 = menu.renderTree("/draw", "v1")
            val draw2 = menu.renderTree("/draw", "v2")
            val help = menu.renderTree("/help", "tree")
            assertNotNull(draw1); assertNotNull(draw2); assertNotNull(help)
            // 期望：/draw 只剩最新一张（v2），/help 一张，共 2 个文件
            val treeFiles = Files.list(tmp).use { paths ->
                paths.filter { it.fileName.toString().startsWith("menu-tree-") && it.toString().endsWith(".png") }.toList()
            }
            assertTrue(treeFiles.size == 2, "应只有 2 个子树文件（/draw 一张 + /help 一张），实际 ${treeFiles.size}: $treeFiles")
            assertTrue(treeFiles.any { it.toString() == draw2!!.file }, "/draw 应保留最新版本")
            assertTrue(treeFiles.any { it.toString() == help!!.file }, "/help 应保留")
        }
    }

    private fun assertPngMagic(bytes: ByteArray) {
        assertTrue(bytes.size >= PNG_MAGIC.size, "字节数不足以包含 PNG 魔数")
        for (i in PNG_MAGIC.indices) {
            assertTrue(bytes[i] == PNG_MAGIC[i], "PNG 魔数第 $i 字节不匹配")
        }
    }
}
