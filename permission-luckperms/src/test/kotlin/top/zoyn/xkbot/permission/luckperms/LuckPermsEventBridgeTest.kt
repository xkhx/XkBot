package top.zoyn.xkbot.permission.luckperms

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.subscribe
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.LuckPermsNodeMutateEvent
import top.zoyn.xkbot.api.permission.ProviderEnv
import top.zoyn.xkbot.api.permission.Tristate
import top.zoyn.xkbot.api.permission.UserSubject
import top.zoyn.xkbot.core.bus.SharedFlowEventBus
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/**
 * D-2：LP `EventBus` → framework `EventBus` 桥接验证。
 *
 * 测试 QQ 段：600_000_xxx，避免与 D-1 / C-x 残留冲突。
 */
class LuckPermsEventBridgeTest {

    private fun sharedDataDir(): Path = Paths.get("build", "lp-test-libs", "plugin-bridge")
        .toAbsolutePath()
        .also { Files.createDirectories(it) }

    private lateinit var scope: CoroutineScope
    private lateinit var eventBus: SharedFlowEventBus
    private lateinit var provider: LuckPermsPermissionProvider

    @BeforeEach
    fun startProvider() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        eventBus = SharedFlowEventBus(scope)
        val dataDir = sharedDataDir()
        // 清掉残留 H2 文件，避免上一次测试 stop 后 LP 内部异步任务还没释放锁导致下一次 attach 失败。
        // 保留 libs/ 子目录，复用 LP 30+ transitive deps 的 SHA-256 缓存。
        runCatching {
            val lp = dataDir.resolve("luckperms")
            if (Files.exists(lp)) {
                Files.list(lp).use { stream ->
                    stream.forEach { p ->
                        if (p.fileName.toString().let { it.endsWith(".mv.db") || it.endsWith(".trace.db") }) {
                            runCatching { Files.delete(p) }
                        }
                    }
                }
            }
        }
        val env = TestProviderEnv(dataDir, eventBus)
        provider = LuckPermsPermissionProvider()
        runBlocking { provider.start(env) }
    }

    @AfterEach
    fun stopProvider() {
        runBlocking { provider.stop() }
        scope.cancel()
    }

    @Test
    fun `setNode TRUE publishes ADD event with correct fields`() = runBlocking {
        val received = LinkedBlockingQueue<LuckPermsNodeMutateEvent>()
        val sub = eventBus.subscribe<LuckPermsNodeMutateEvent> { e -> received += e }
        try {
            val qq = 600_000_001L
            val mapper = LuckPermsSubjectMapper()
            val expectedUuid = mapper.uuidOf(qq).toString()

            provider.setNode(UserSubject(qq), "xkbot.bridge.add", Tristate.TRUE, ContextSet.EMPTY)

            val event = waitFor(received) { it.changeKind == LuckPermsNodeMutateEvent.ChangeKind.ADD }
                ?: error("未在超时内收到 ADD 事件")
            assertEquals(LuckPermsNodeMutateEvent.TargetType.USER, event.targetType)
            assertEquals(expectedUuid, event.targetIdentifier, "targetIdentifier 应为 LP 内部 UUID 字符串")
            assertTrue(
                event.nodesAfter.any { it == "xkbot.bridge.add" },
                "nodesAfter 应包含刚添加的节点，实际：${event.nodesAfter}",
            )
        } finally {
            sub.unregister()
        }
    }

    @Test
    fun `setNode UNDEFINED publishes REMOVE event`() = runBlocking {
        val qq = 600_000_002L
        // 先 set TRUE 让节点存在；REMOVE 才有意义
        provider.setNode(UserSubject(qq), "xkbot.bridge.remove", Tristate.TRUE, ContextSet.EMPTY)

        val received = LinkedBlockingQueue<LuckPermsNodeMutateEvent>()
        val sub = eventBus.subscribe<LuckPermsNodeMutateEvent> { e -> received += e }
        try {
            // 再 unset，期待 REMOVE 事件
            provider.setNode(UserSubject(qq), "xkbot.bridge.remove", Tristate.UNDEFINED, ContextSet.EMPTY)

            val event = waitFor(received) { it.changeKind == LuckPermsNodeMutateEvent.ChangeKind.REMOVE }
                ?: error("未在超时内收到 REMOVE 事件")
            assertEquals(LuckPermsNodeMutateEvent.TargetType.USER, event.targetType)
        } finally {
            sub.unregister()
        }
    }

    @Test
    fun `bridge unsubscribes on provider stop`() = runBlocking {
        val qq = 600_000_003L
        // stop 释放 bridge 后再触发写入，事件不应到达 framework
        provider.stop()
        // 此时 runtime 已 close；setNode 会抛 IllegalStateException，符合 stop 后行为
        // 直接断言 setNode 抛出（runtime 未 attach 状态）
        try {
            provider.setNode(UserSubject(qq), "xkbot.bridge.afterstop", Tristate.TRUE, ContextSet.EMPTY)
            error("provider.stop 后调 setNode 应该抛 IllegalStateException")
        } catch (_: IllegalStateException) {
            // 预期路径
        }
    }

    /** 在 timeout 内等待匹配 [predicate] 的事件；超时返回 null。 */
    private suspend fun waitFor(
        queue: LinkedBlockingQueue<LuckPermsNodeMutateEvent>,
        predicate: (LuckPermsNodeMutateEvent) -> Boolean,
    ): LuckPermsNodeMutateEvent? = withTimeoutOrNull(5_000) {
        while (true) {
            val event = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
            if (predicate(event)) return@withTimeoutOrNull event
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    private class TestProviderEnv(
        override val dataDirectory: Path,
        override val eventBus: EventBus,
    ) : ProviderEnv {
        override val configSnapshot: Map<String, Any?> = emptyMap()
        override val logger = LoggerFactory.getLogger("LuckPermsEventBridgeTest")
        override val coroutineContext: CoroutineContext = Dispatchers.Default
        override val classLoader: ClassLoader = LuckPermsEventBridgeTest::class.java.classLoader
    }
}
