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

    private fun assertPngMagic(bytes: ByteArray) {
        assertTrue(bytes.size >= PNG_MAGIC.size, "字节数不足以包含 PNG 魔数")
        for (i in PNG_MAGIC.indices) {
            assertTrue(bytes[i] == PNG_MAGIC[i], "PNG 魔数第 $i 字节不匹配")
        }
    }
}
