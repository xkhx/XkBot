package top.zoyn.xkbot.image

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import java.nio.file.Files
import java.nio.file.Path

/**
 * 端到端渲染验证：Compose DSL → PNG 字节 / 本地文件 / 消息段。
 *
 * 需要 headless（build.gradle.kts 已设 `java.awt.headless=true`）。
 * Linux CI 若无字体只是中文渲染为方块，不影响 PNG 字节断言。
 */
class ImageRendererTest {

    /** PNG 文件魔数：89 50 4E 47 0D 0A 1A 0A。 */
    private val PNG_MAGIC = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )

    @Test
    fun `渲染 Markdown 卡片产出有效 PNG（含表格与代码块）`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val md = """
                # 每日播报

                过去 24 小时共 **128** 条消息，*32* 人参与。

                | 成员 | 条数 |
                |---|--:|
                | 小明 | 32 |
                | 小红 | 18 |

                - [x] 已含任务列表
                - [ ] 代码块下面

                ```kotlin
                val x = 1
                ```
            """.trimIndent()

            val png = renderer.renderToPng(content = MenuCard.markdown(md))
            assertTrue(png.size > 1000, "PNG 字节数应远大于 0，实际 ${png.size}")
            assertPngMagic(png)
        }
    }

    @Test
    fun `渲染空 Markdown 不抛异常`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val png = renderer.renderToPng(content = MenuCard.markdown(""))
            assertPngMagic(png)
        }
    }

    @Test
    fun `渲染菜单卡片产出有效 PNG 字节`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val png = renderer.renderToPng(
                content = MenuCard.menu(
                    title = "命令菜单",
                    subtitle = "前缀 / 或 #",
                    items = listOf(
                        MenuCard.MenuItem("/draw <提示词>", "AI 绘图"),
                        MenuCard.MenuItem("/help", "查看帮助"),
                    ),
                ),
            )
            assertTrue(png.size > 100, "PNG 字节数应远大于 0，实际 ${png.size}")
            assertPngMagic(png)
        }
    }

    @Test
    fun `渲染键值卡片写入文件并返回 Image 段`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val seg = renderer.renderToImageSegment(
                namePrefix = "status",
                content = MenuCard.keyValue(
                    title = "运行状态",
                    rows = listOf(
                        "版本" to "1.2.0",
                        "运行时长" to "3 天 12 小时",
                        "已连接群" to "8",
                    ),
                ),
            )
            // 返回的是 Image 段，file 指向真实存在的本地 PNG
            val file = Path.of(seg.file)
            assertTrue(Files.exists(file), "渲染产物文件应存在：${seg.file}")
            assertTrue(seg.file.startsWith(tmp.toAbsolutePath().toString()), "应在输出目录下")
            assertTrue(seg.file.endsWith(".png"))
            assertPngMagic(Files.readAllBytes(file))
            assertTrue(seg.file.contains("status-"), "文件名应带 namePrefix")
        }
    }

    @Test
    fun `连续渲染文件名不冲突`(@TempDir tmp: Path) = runBlocking {
        ImageRenderer(tmp).use { renderer ->
            val a = renderer.renderToImageSegment(content = MenuCard.menu("A", emptyList()))
            val b = renderer.renderToImageSegment(content = MenuCard.menu("B", emptyList()))
            assertTrue(a.file != b.file, "两次渲染文件名应不同")
        }
    }

    private fun assertPngMagic(bytes: ByteArray) {
        assertTrue(bytes.size >= PNG_MAGIC.size, "字节数不足以包含 PNG 魔数")
        for (i in PNG_MAGIC.indices) {
            assertEquals(PNG_MAGIC[i], bytes[i], "PNG 魔数第 $i 字节不匹配")
        }
    }
}
