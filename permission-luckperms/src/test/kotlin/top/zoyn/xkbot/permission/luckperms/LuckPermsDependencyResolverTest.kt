package top.zoyn.xkbot.permission.luckperms

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * 验证 [LuckPermsDependencyResolver] 真正调到 LP DependencyManagerImpl 备用构造器、
 * 文件落盘、以及 `shouldAutoLoad` 过滤生效。
 *
 * 性能：用固定缓存目录 `build/lp-test-libs/resolver`，首次 60s 下载，后续走 LP 自家
 * SHA-256 缓存秒级返回；`./gradlew clean` 会清空。`maxParallelForks=1` 保证多个测试
 * 类不会并行写同一目录。
 */
class LuckPermsDependencyResolverTest {

    private val logger = LoggerFactory.getLogger(LuckPermsDependencyResolverTest::class.java)

    private fun cacheDir(): Path = Paths.get("build", "lp-test-libs", "resolver")
        .toAbsolutePath()
        .also { Files.createDirectories(it) }

    @Test
    fun `resolve downloads expected dependencies`() {
        val resolver = LuckPermsDependencyResolver(cacheDir(), logger)
        val deps = resolver.resolve()

        // 保守下限：LP 5.5 的 globalDependencies + transitives 大约 30+ 个
        assertTrue(deps.size >= 25, "应至少解析 25 个依赖，实际 ${deps.size}")

        // 每个 path 文件实际存在
        deps.forEach { dep ->
            assertTrue(Files.exists(dep.path), "依赖文件不存在 ${dep.name}: ${dep.path}")
        }

        // 不应出现 ASM / JAR_RELOCATOR（这些 shouldAutoLoad=false，给 LP 内部隔离 CL 用）
        val names = deps.map { it.name }.toSet()
        assertFalse(names.contains("ASM"), "ASM 不应出现在 lp-CL 候选；names=$names")
        assertFalse(names.contains("ASM_COMMONS"), "ASM_COMMONS 不应出现在 lp-CL 候选")
        assertFalse(names.contains("JAR_RELOCATOR"), "JAR_RELOCATOR 不应出现在 lp-CL 候选")
    }

    @Test
    fun `resolved paths point to original jars not relocated`() {
        // resolver 返回原版 jar（不是 *-remapped.jar）：LP common.jar 的字节码引用未 relocated 包名，
        // lp-CL 必须用原版 jar。该断言锁住此契约。
        val resolver = LuckPermsDependencyResolver(cacheDir(), logger)
        val deps = resolver.resolve()
        deps.forEach { dep ->
            val name = dep.path.fileName.toString()
            assertFalse(
                name.contains("-remapped"),
                "lp-CL 不应使用 relocated jar，发现 $name（${dep.name}）",
            )
        }
    }

    @Test
    fun `resolve is idempotent on cached directory`() {
        val resolver = LuckPermsDependencyResolver(cacheDir(), logger)
        // 先确保已下载（前两个 test 已经拉过；这条独立运行也能保证）
        resolver.resolve()
        val first = resolver.resolve()  // 第一次

        val started = System.nanoTime()
        val second = resolver.resolve()
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertTrue(elapsedMs < 10_000, "缓存命中后第二次 resolve 应 < 10s，实际 ${elapsedMs}ms")
        assertTrue(first.size == second.size, "两次 resolve 返回的 dep 数应一致")
    }
}
