package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.ProviderEnv
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID
import kotlin.coroutines.CoroutineContext

/**
 * C-3：[BotLuckPermsPlugin.wrapAsSender] 反射调用验证。
 *
 * 关键断言：
 * - 返回值由 lp-CL 加载（LP `Sender` 是 lp-CL only）
 * - 反射调 `getName / getUniqueId / isConsole`：值与构造参数一致
 * - 反射调 `sendMessage(Component)`：replySink 被调，纯文本被传回
 * - 反射调 `hasPermission(node)`：permissionCheckSink 被调，值正确路由
 *
 * Adventure `Component` 在 lp-CL；构造 Component 实例本身要反射，但本测试可借助
 * `LP common` 的 `me.lucko.luckperms.common.locale.Message` 等已有 Component，
 * 或直接反射调 `Component.text(String)` 静态方法。这里走静态方法路径。
 */
class BotXkBotSenderTest {

    private fun sharedDataDir(): Path = Paths.get("build", "lp-test-libs", "plugin-load")
        .toAbsolutePath()
        .also { Files.createDirectories(it) }

    @Test
    fun `wrapAsSender produces lp-CL Sender with sinks routed correctly`() {
        val env = TestProviderEnv(sharedDataDir())
        LuckPermsRuntime.attach(env).use { runtime ->
            val replyCaptured = mutableListOf<String>()
            val permissionRequests = mutableListOf<String>()

            val replySink: (String) -> Unit = { replyCaptured += it }
            val permissionCheckSink: (String) -> String = { node ->
                permissionRequests += node
                if (node == "xkbot.allowed") "TRUE" else "UNDEFINED"
            }

            val testUuid = UUID(0L, 400_000_001L)
            val wrapAsSender = runtime.pluginAny.javaClass.getMethod(
                "wrapAsSender",
                UUID::class.java,
                String::class.java,
                java.lang.Boolean.TYPE,
                Function1::class.java,
                Function1::class.java,
            )

            val senderAny: Any = runtime.runOnIsolatedClassLoader {
                wrapAsSender.invoke(
                    runtime.pluginAny,
                    testUuid,
                    "TestUser",
                    /* isConsole = */ false,
                    replySink,
                    permissionCheckSink,
                ) ?: error("wrapAsSender returned null")
            }

            // 1. 返回值 由 lp-CL 加载
            assertSame(
                runtime.isolatedClassLoader,
                senderAny.javaClass.classLoader,
                "Sender 实例应由 lp-CL 加载",
            )

            // 2. 名字 / UUID / isConsole 一致
            val getName = senderAny.javaClass.getMethod("getName")
            assertEquals("TestUser", getName.invoke(senderAny) as String)

            val getUniqueId = senderAny.javaClass.getMethod("getUniqueId")
            assertEquals(testUuid, getUniqueId.invoke(senderAny) as UUID)

            val isConsole = senderAny.javaClass.getMethod("isConsole")
            assertEquals(false, isConsole.invoke(senderAny) as Boolean)

            // 3. sendMessage(Component): 反射构造 Component.text("hello world")
            val componentCls = runtime.isolatedClassLoader.loadClass("net.kyori.adventure.text.Component")
            val textMethod = componentCls.getMethod("text", String::class.java)
            val helloComponent = textMethod.invoke(null, "hello world")
            val sendMessage = senderAny.javaClass.getMethod("sendMessage", componentCls)
            runtime.runOnIsolatedClassLoader { sendMessage.invoke(senderAny, helloComponent) }
            assertTrue(
                replyCaptured.any { it.contains("hello world") },
                "replySink 应收到 \"hello world\"，实际收到 $replyCaptured",
            )

            // 4. hasPermission: TRUE / UNDEFINED 路由
            val hasPermission = senderAny.javaClass.getMethod("hasPermission", String::class.java)
            assertEquals(
                true,
                runtime.runOnIsolatedClassLoader { hasPermission.invoke(senderAny, "xkbot.allowed") } as Boolean,
            )
            assertEquals(
                false,
                runtime.runOnIsolatedClassLoader { hasPermission.invoke(senderAny, "xkbot.unknown") } as Boolean,
            )
            assertTrue(permissionRequests.contains("xkbot.allowed"))
            assertTrue(permissionRequests.contains("xkbot.unknown"))
        }
    }

    @Test
    fun `console wrapper has hasPermission always TRUE and isConsole true`() {
        val env = TestProviderEnv(sharedDataDir())
        LuckPermsRuntime.attach(env).use { runtime ->
            val replyCaptured = mutableListOf<String>()

            val testUuid = UUID(0L, 0L)
            val wrapAsSender = runtime.pluginAny.javaClass.getMethod(
                "wrapAsSender",
                UUID::class.java,
                String::class.java,
                java.lang.Boolean.TYPE,
                Function1::class.java,
                Function1::class.java,
            )

            val senderAny: Any = runtime.runOnIsolatedClassLoader {
                wrapAsSender.invoke(
                    runtime.pluginAny,
                    testUuid,
                    "Console",
                    /* isConsole = */ true,
                    /* replySink = */ { line: String -> replyCaptured += line },
                    /* permissionCheckSink = */ { _: String -> "TRUE" },
                ) ?: error("wrapAsSender returned null")
            }

            val isConsole = senderAny.javaClass.getMethod("isConsole")
            assertEquals(true, isConsole.invoke(senderAny) as Boolean)

            val hasPermission = senderAny.javaClass.getMethod("hasPermission", String::class.java)
            assertEquals(
                true,
                runtime.runOnIsolatedClassLoader { hasPermission.invoke(senderAny, "anything.here") } as Boolean,
            )
        }
    }

    private class TestProviderEnv(
        override val dataDirectory: Path,
    ) : ProviderEnv {
        override val configSnapshot: Map<String, Any?> = emptyMap()
        override val logger = LoggerFactory.getLogger("BotXkBotSenderTest")
        override val coroutineContext: CoroutineContext = Dispatchers.Default
        override val classLoader: ClassLoader = BotXkBotSenderTest::class.java.classLoader
    }
}
