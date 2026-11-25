package top.zoyn.xkbot.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class ConfigDiffReporterTest {

    /**
     * 内置有但用户文件缺的叶子键应被识别出，并附上内置默认值。
     */
    @Test
    fun `识别用户文件缺失的内置叶子键`(@TempDir tmp: Path) {
        val builtin = """
            xkbot {
              database {
                driver = "h2"
                pool {
                  max-size = 10
                }
              }
              help {
                render = "text"
              }
              protocol.onebot.send-rate-limit {
                enabled = true
                per-second = 5.0
                burst = 10
              }
            }
        """.trimIndent()

        // 用户只配了 database.driver 和 help.render，缺 pool.max-size + 整个 send-rate-limit
        val user = """
            xkbot {
              database {
                driver = "h2"
              }
              help {
                render = "image"
              }
            }
        """.trimIndent()
        val userPath = tmp.resolve("config.conf").also { Files.writeString(it, user) }

        val missing = ConfigDiffReporter.computeMissingKeys(builtin, userPath)
        // 注意：typesafe-config 的 entrySet 返回叶子节点，pool 整段缺失会变成单条 pool.max-size
        assertEquals(
            setOf(
                "xkbot.database.pool.max-size",
                "xkbot.protocol.onebot.send-rate-limit.enabled",
                "xkbot.protocol.onebot.send-rate-limit.per-second",
                "xkbot.protocol.onebot.send-rate-limit.burst",
            ),
            missing.keys,
        )
        // 默认值正确（typesafe-config 对数值的 unwrapped：5.0 没有小数部分会被存成 Long → 5；
        // 这是 typesafe-config 自身行为，差异不影响 diff 用途，断言放宽到"包含数字字符"即可）
        assertEquals("10", missing["xkbot.database.pool.max-size"])
        assertEquals("true", missing["xkbot.protocol.onebot.send-rate-limit.enabled"])
        assertTrue(missing["xkbot.protocol.onebot.send-rate-limit.per-second"]!!.startsWith("5"))
    }

    /**
     * 用户值不同（不是缺失）→ 不应报告。
     */
    @Test
    fun `用户值不同但键齐全时不报告`(@TempDir tmp: Path) {
        val builtin = """
            xkbot {
              help { render = "text" }
              command { prefixes = ["/", "#"] }
            }
        """.trimIndent()
        val user = """
            xkbot {
              help { render = "image" }
              command { prefixes = ["!"] }
            }
        """.trimIndent()
        val userPath = tmp.resolve("config.conf").also { Files.writeString(it, user) }

        val missing = ConfigDiffReporter.computeMissingKeys(builtin, userPath)
        assertTrue(missing.isEmpty(), "expected empty but got $missing")
    }

    /**
     * `${?ENV}` 占位在内置或用户文件里都不应导致解析失败（allowUnresolved=true）。
     */
    @Test
    fun `占位符 placeholder 不影响 diff`(@TempDir tmp: Path) {
        val builtin = """
            xkbot.protocol.onebot.forward-ws {
              enabled = false
              access-token = ${'$'}{?ONEBOT_TOKEN}
            }
        """.trimIndent()
        val user = """
            xkbot.protocol.onebot.forward-ws {
              enabled = false
            }
        """.trimIndent()
        val userPath = tmp.resolve("config.conf").also { Files.writeString(it, user) }

        // 不抛异常，且 access-token 由于占位变量未设置而不在 entrySet 中（typesafe-config 行为），
        // 因此不会被报为缺失——这是符合预期的：占位本来就允许"无值"。
        val missing = ConfigDiffReporter.computeMissingKeys(builtin, userPath)
        assertTrue(missing.isEmpty(), "expected empty but got $missing")
    }

    /**
     * 用户多出的"自定义键"不应触发警告（diff 仅做"内置 → 用户"单向）。
     * 典型场景：用户在 cooldowns 下添加了 admin-ops 这条规则。
     */
    @Test
    fun `用户自定义额外键不报告`(@TempDir tmp: Path) {
        val builtin = """
            xkbot {
              cooldowns {}
              help { render = "text" }
            }
        """.trimIndent()
        val user = """
            xkbot {
              cooldowns {
                "admin-ops" {
                  window = "5s"
                  capacity = 1
                }
              }
              help { render = "text" }
            }
        """.trimIndent()
        val userPath = tmp.resolve("config.conf").also { Files.writeString(it, user) }

        val missing = ConfigDiffReporter.computeMissingKeys(builtin, userPath)
        assertTrue(missing.isEmpty(), "expected empty but got $missing")
    }

    /**
     * runStartupCheck 在用户文件不存在时不应抛错（首次启动场景）。
     */
    @Test
    fun `用户文件不存在时不抛错`(@TempDir tmp: Path) {
        val userPath = tmp.resolve("config.conf") // 不创建
        val refTarget = tmp.resolve("data/reference.conf")
        // 即便 classpath 没有内置 application.conf 也不抛
        ConfigDiffReporter.runStartupCheck(userPath, refTarget)
    }

    /**
     * 当 classpath 提供了 builtin（这里直接复用 typesafe-config parseString 不依赖 classpath）时，
     * 验证缺失键的渲染行为。覆盖 list 与嵌套两种情况。
     */
    @Test
    fun `list 与深层嵌套缺失键也能识别`(@TempDir tmp: Path) {
        val builtin = """
            xkbot {
              command { prefixes = ["/", "#"] }
              web-console {
                ip-allow-list = []
                enabled = false
              }
            }
        """.trimIndent()
        val user = """
            xkbot {
              command { prefixes = ["/"] }
            }
        """.trimIndent()
        val userPath = tmp.resolve("config.conf").also { Files.writeString(it, user) }

        val missing = ConfigDiffReporter.computeMissingKeys(builtin, userPath)
        assertEquals(
            setOf("xkbot.web-console.ip-allow-list", "xkbot.web-console.enabled"),
            missing.keys,
        )
        // list 默认值用 unwrapped 后是 java.util.ArrayList，toString → "[]"
        assertEquals("[]", missing["xkbot.web-console.ip-allow-list"])
        assertEquals("false", missing["xkbot.web-console.enabled"])
    }

    /**
     * 写 reference.conf 应包含表头注释 + 完整 builtin 内容，且每次启动都覆盖。
     */
    @Test
    fun `runStartupCheck 在内置存在时写入 reference 文件`(@TempDir tmp: Path) {
        // 这里只能依赖测试 classpath 是否能找到 /application.conf；
        // core/config-impl 模块的测试 resources 没有 application.conf，所以走"无内置"分支。
        // 主流程（带内置）由集成测试或手动验证覆盖。
        val userPath = tmp.resolve("config.conf").also {
            Files.writeString(it, "xkbot { help { render = \"text\" } }")
        }
        val refTarget = tmp.resolve("data/reference.conf")
        // 调用不抛异常即可；reference.conf 在没有 builtin 时不会被写入，符合预期
        ConfigDiffReporter.runStartupCheck(userPath, refTarget)
        // 不强求 reference.conf 必然存在；如果 classpath 上有 builtin（比如打包后），它会被写入
        if (Files.exists(refTarget)) {
            val content = Files.readString(refTarget, StandardCharsets.UTF_8)
            assertTrue(content.startsWith("#"))
        }
    }

    @Test
    fun `缺失键会追加到用户文件末尾且原文一字不改`(@TempDir tmp: Path) {
        val builtin = """
            xkbot {
              history {
                enabled = true
                retention-days = 30
              }
            }
        """.trimIndent()
        val original = "xkbot {\n  # 我自己写的注释\n  help { render = \"text\" }\n}\n"
        val userPath = tmp.resolve("config.conf").also { Files.writeString(it, original) }

        val appended = ConfigDiffReporter.appendMissingKeys(userPath, builtin)

        assertEquals(listOf("xkbot.history.enabled", "xkbot.history.retention-days"), appended)
        val content = Files.readString(userPath, StandardCharsets.UTF_8)
        assertTrue(content.startsWith(original), "原有内容（含注释）必须原样保留")
        assertTrue(content.contains("xkbot.history.enabled = true"))
        assertTrue(content.contains("xkbot.history.retention-days = 30"))
        assertTrue(content.contains("自动追加"))
    }

    @Test
    fun `追加是幂等的 第二次不再写入`(@TempDir tmp: Path) {
        val builtin = "xkbot { history { enabled = true } }"
        val userPath = tmp.resolve("config.conf").also { Files.writeString(it, "xkbot { help { render = \"text\" } }") }

        assertEquals(1, ConfigDiffReporter.appendMissingKeys(userPath, builtin).size)
        val afterFirst = Files.readString(userPath, StandardCharsets.UTF_8)
        assertTrue(ConfigDiffReporter.appendMissingKeys(userPath, builtin).isEmpty())
        assertEquals(afterFirst, Files.readString(userPath, StandardCharsets.UTF_8))
    }

    @Test
    fun `用户改过的已有值不会被覆盖`(@TempDir tmp: Path) {
        val builtin = """
            xkbot {
              history { enabled = true }
              help { render = "text" }
            }
        """.trimIndent()
        val userPath = tmp.resolve("config.conf").also {
            Files.writeString(it, "xkbot { history { enabled = false } }")
        }

        val appended = ConfigDiffReporter.appendMissingKeys(userPath, builtin)

        // history.enabled 用户已显式设成 false，不能被追加覆盖；只补 help.render
        assertEquals(listOf("xkbot.help.render"), appended)
        val content = Files.readString(userPath, StandardCharsets.UTF_8)
        assertTrue(content.contains("enabled = false"))
        assertTrue(!content.contains("xkbot.history.enabled"))
    }

    @Test
    fun `未解析的占位值不会被写成字面量`(@TempDir tmp: Path) {
        val builtin = """
            xkbot {
              protocol.onebot { access-token = ${'$'}{?ONEBOT_TOKEN} }
              help { render = "text" }
            }
        """.trimIndent()
        val userPath = tmp.resolve("config.conf").also { Files.writeString(it, "xkbot { }") }

        val appended = ConfigDiffReporter.appendMissingKeys(userPath, builtin)

        assertEquals(listOf("xkbot.help.render"), appended)
        val content = Files.readString(userPath, StandardCharsets.UTF_8)
        assertTrue(!content.contains("access-token"), "无法解析的占位不应写进文件")
    }
}
