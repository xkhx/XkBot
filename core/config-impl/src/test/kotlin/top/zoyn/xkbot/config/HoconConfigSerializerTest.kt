package top.zoyn.xkbot.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import top.zoyn.xkbot.api.config.ConfigSource
import java.nio.file.Files
import java.nio.file.Path

class HoconConfigSerializerTest {

    private val serializer = HoconConfigSerializer()
    private val loader = HopliteConfigLoader()

    @Test
    fun `渲染默认实例可被 Hoplite 加载回相同对象`(@TempDir tmp: Path) {
        val expected = SampleConfig()
        val text = serializer.render(expected)
        // 头部注释存在
        assertTrue(text.startsWith("#"))

        val file = tmp.resolve("sample.conf")
        Files.writeString(file, text)
        val loaded = loader.load(SampleConfig::class, ConfigSource.File(file))
        assertEquals(expected, loaded)
    }

    @Test
    fun `渲染嵌套 + 列表 + 枚举可往返`(@TempDir tmp: Path) {
        val expected = SampleConfig(
            greeting = "hi",
            tags = listOf("a", "b", "c"),
            nested = NestedConfig(retry = 7, mode = SampleMode.STRICT),
        )
        val text = serializer.render(expected)
        val file = tmp.resolve("sample2.conf")
        Files.writeString(file, text)
        val loaded = loader.load(SampleConfig::class, ConfigSource.File(file))
        assertEquals(expected, loaded)
    }

    data class SampleConfig(
        val greeting: String = "你好",
        val tags: List<String> = listOf("default"),
        val nested: NestedConfig = NestedConfig(),
    )

    data class NestedConfig(
        val retry: Int = 3,
        val mode: SampleMode = SampleMode.LOOSE,
    )

    enum class SampleMode { STRICT, LOOSE }
}
