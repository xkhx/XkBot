package top.zoyn.xkbot.permission.luckperms

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

/**
 * 验证 [LuckPermsIsolatedClassLoader] 的 parent-last + 白名单语义。
 *
 * 关键点：
 * - 白名单内的类（SLF4J / JDK / Kotlin stdlib）应直接走 parent，与 framework 共享同一个 Class。
 * - 白名单外、且在 child URL 上的类应被 child-first 命中。
 * - 白名单外、且不在 child URL 上的类应走 parent fallback（典型例子：自家
 *   `BotLuckPermsBootstrap` 的字节码在 framework `permission-luckperms/classes` 输出里，
 *   不会进 lp-CL 的 URL 集合）。
 */
class LuckPermsIsolatedClassLoaderTest {

    private val parent: ClassLoader = LuckPermsIsolatedClassLoaderTest::class.java.classLoader

    @Test
    fun `child first - child URL 上的类由 lp-CL 加载`(@TempDir tmp: Path) {
        val fakeFqn = "top.zoyn.xkbot.test.fake.FakeService"
        val jar = writeFakeJar(tmp, fakeFqn)

        val cl = LuckPermsIsolatedClassLoader(arrayOf(jar.toUri().toURL()), parent)
        cl.use {
            val loaded = it.loadClass(fakeFqn)
            assertSame(it, loaded.classLoader, "fake class 应由 lp-CL 加载")
            // parent 不可见：framework-CL 上没有这个 fake jar
            assertThrows(ClassNotFoundException::class.java) { parent.loadClass(fakeFqn) }
        }
    }

    @Test
    fun `whitelist - SLF4J Logger 由 parent 提供`() {
        val cl = LuckPermsIsolatedClassLoader(arrayOf(), parent)
        cl.use {
            val viaIsolated = it.loadClass("org.slf4j.Logger")
            val viaParent = parent.loadClass("org.slf4j.Logger")
            assertSame(viaParent, viaIsolated, "SLF4J 接口必须共享，不能由 lp-CL 重新加载")
        }
    }

    @Test
    fun `whitelist - kotlin stdlib 由 parent 提供`() {
        val cl = LuckPermsIsolatedClassLoader(arrayOf(), parent)
        cl.use {
            val viaIsolated = it.loadClass("kotlin.Unit")
            val viaParent = parent.loadClass("kotlin.Unit")
            assertSame(viaParent, viaIsolated)
        }
    }

    @Test
    fun `parent fallback - 不在白名单也不在 child URL 上 走 parent`() {
        val cl = LuckPermsIsolatedClassLoader(arrayOf(), parent)
        cl.use {
            // LuckPermsRuntime：包前缀 top.zoyn.xkbot.permission.luckperms. 不在白名单，
            // lp-CL URL 为空 → child-first 必失败 → 落到 parent fallback。
            // 用 LuckPermsRuntime（framework-CL 类，自己是 framework 工具）作为 anchor，
            // 旧用例的 `BotLuckPermsBootstrap` 已搬到 lp 子包并由 lp-CL 加载，不再适合做本测试。
            val loaded = it.loadClass("top.zoyn.xkbot.permission.luckperms.LuckPermsRuntime")
            assertSame(parent, loaded.classLoader, "应由 parent 解析（child-first 失败后兜底）")
            // 完全不存在的类：child fail + parent fail → ClassNotFoundException
            assertThrows(ClassNotFoundException::class.java) {
                it.loadClass("top.zoyn.xkbot.test.does.not.Exist")
            }
        }
    }

    /** 用 [JarOutputStream] 在 [tmp] 写一个仅含 [fqn] 一个类的 jar，类是空 stub。 */
    private fun writeFakeJar(tmp: Path, fqn: String): Path {
        val jarPath = tmp.resolve("fake-${fqn.hashCode().toUInt().toString(16)}.jar")
        val classBytes = generateMinimalClass(fqn)
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
        }
        Files.newOutputStream(jarPath).use { fos ->
            JarOutputStream(fos, manifest).use { jos ->
                val entryName = fqn.replace('.', '/') + ".class"
                jos.putNextEntry(JarEntry(entryName))
                jos.write(classBytes)
                jos.closeEntry()
            }
        }
        return jarPath
    }

    /**
     * 生成一个最小可加载的 class 文件字节码：
     * - JVM ClassFile 格式 v52（Java 8）
     * - public class，extends java/lang/Object，无字段、无方法（连默认构造器也省了，
     *   因为我们只 [Class.forName] / [ClassLoader.loadClass] 不实例化）
     */
    private fun generateMinimalClass(fqn: String): ByteArray {
        val internalName = fqn.replace('.', '/')
        val out = ByteArrayOutputStream()
        val dout = java.io.DataOutputStream(out)
        // 魔数 + 次版本 + 主版本（Java 8 = 52）
        dout.writeInt(0xCAFEBABE.toInt())
        dout.writeShort(0)
        dout.writeShort(52)

        // 常量池：6 项（index 1..5）
        dout.writeShort(6)
        // #1: Utf8 = thisClassName
        dout.writeByte(1); dout.writeUTF(internalName)
        // #2: Utf8 = "java/lang/Object"
        dout.writeByte(1); dout.writeUTF("java/lang/Object")
        // #3: Class = #1
        dout.writeByte(7); dout.writeShort(1)
        // #4: Class = #2
        dout.writeByte(7); dout.writeShort(2)
        // #5: Utf8 = "Code"（保留给未来；这里没方法用不到，但占位无害）
        dout.writeByte(1); dout.writeUTF("Code")

        // access_flags: ACC_PUBLIC | ACC_SUPER
        dout.writeShort(0x0021)
        // this_class = #3
        dout.writeShort(3)
        // super_class = #4
        dout.writeShort(4)
        // interfaces_count = 0
        dout.writeShort(0)
        // fields_count = 0
        dout.writeShort(0)
        // methods_count = 0
        dout.writeShort(0)
        // attributes_count = 0
        dout.writeShort(0)

        dout.flush()
        return out.toByteArray()
    }
}
