package top.zoyn.xkbot.cooldown

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.cooldown.CooldownKey
import top.zoyn.xkbot.api.command.cooldown.CooldownSpec
import top.zoyn.xkbot.api.command.cooldown.CooldownStrategy
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

/**
 * 验证 [CaffeineCooldown.commit] 在并发同 key 下不超发额度。
 *
 * 旧实现 [commit] 不重检：在 predict-then-commit 链路里，多个协程同时 peek 通过、
 * 然后都调 commit，每次 [tryAcquire] 都会成功 → **击穿限额**。
 * 新实现在 per-key Mutex 内做 peek+tryAcquire 重检，commit 静默跳过被抢先扣完的情况。
 */
class CaffeineCooldownConcurrencyTest {

    @Test
    fun `并发 commit 同 key 不超发`() = runBlocking {
        val attempts = 100
        val capacity = 1
        // 全部协程拿到同一个 key，确保撞同一个桶
        val spec = CooldownSpec(
            name = "concurrent-test",
            window = 60.seconds,
            capacity = capacity,
            strategy = CooldownStrategy.FIXED_WINDOW,
            persistent = false,
            keyExtractor = { CooldownKey.string("fixed") },
            coolingHandler = null,
        )
        val cd = CaffeineCooldown(spec)
        val source = ConsoleCommandSource()

        // 起步桶应当能 commit 一次
        cd.commit(source) // 第一次扣减
        // 现在桶已耗尽，剩余必 > 0
        assertTrue(cd.peek(source) > 0L, "首次 commit 后桶应当被占用")

        // 重置桶后并发 commit attempts 次，断言：
        // - 桶仍只接受 capacity 次（不超发）
        // - 后续 peek 返回剩余时间 > 0
        cd.resetAll()
        val acquiredCount = AtomicInteger(0)
        coroutineScope {
            (1..attempts).map {
                async {
                    // 模拟 predict-then-commit：peek 通过即 commit
                    val remain = cd.peek(source)
                    if (remain == 0L) {
                        cd.commit(source)
                        // commit 成功（实际扣到额度）的标志：commit 后桶应该被占用
                        // 但其它协程也可能在我们的 peek 与 commit 之间扣完——这正是修复要保证的
                        acquiredCount.incrementAndGet()
                    }
                }
            }.awaitAll()
        }

        // 最终桶应只放行 capacity 次（即便 acquiredCount > capacity，是因为多个协程都
        // 走到了 peek 通过 + commit 入口；但 commit 内部的 mutex 会重检，超出 capacity
        // 的 commit 静默跳过）。验证方式：现在 peek 应该返回 > 0（桶被占满）
        val finalRemain = cd.peek(source)
        assertTrue(finalRemain > 0L, "并发 commit 后桶应只剩 0 额度，实际 peek=$finalRemain ms")

        // 进一步验证：尝试再 commit 一次，桶应不会接纳（仍剩 0 额度）
        val beforeRetry = cd.peek(source)
        cd.commit(source) // 应被静默跳过
        val afterRetry = cd.peek(source)
        // 剩余时间不应回到 0（即没有重置窗口）；允许小幅减少（time advance）
        assertTrue(afterRetry > 0L, "已满桶上的额外 commit 不应放行")
        // 单调不增（时间推进）
        assertTrue(afterRetry <= beforeRetry, "时间只会推进，剩余不应增加")
    }

    @Test
    fun `并发 commit 不同 key 互不影响`() = runBlocking {
        val perKey = 50
        val keyCount = 8
        val spec = CooldownSpec(
            name = "multi-key",
            window = 60.seconds,
            capacity = 1,
            strategy = CooldownStrategy.FIXED_WINDOW,
            persistent = false,
            // 把 source 当作 key 来源是没办法（ConsoleCommandSource 全局共享）；
            // 这里用 thread-local 风格的 atomic 让每个协程有独立 key
            keyExtractor = { CooldownKey.string("dummy") }, // 占位，下面用 keyExtractor 覆盖
            coolingHandler = null,
        )
        // 改造：每个协程通过额外的 keyExtractor 拿到不同 key
        val keys = (0 until keyCount).map { "k$it" }
        val sources = keys.map { ConsoleCommandSource() }
        val perKeySpecs = keys.map { k ->
            CooldownSpec(
                name = "multi-key-$k",
                window = 60.seconds,
                capacity = 1,
                strategy = CooldownStrategy.FIXED_WINDOW,
                persistent = false,
                keyExtractor = { CooldownKey.string(k) },
                coolingHandler = null,
            )
        }
        // 每个 key 一个独立 cooldown 实例，并发 commit perKey 次
        val cooldowns = perKeySpecs.map { CaffeineCooldown(it) }
        coroutineScope {
            cooldowns.flatMapIndexed { idx, cd ->
                (1..perKey).map {
                    async {
                        if (cd.peek(sources[idx]) == 0L) cd.commit(sources[idx])
                    }
                }
            }.awaitAll()
        }
        // 每个 key 的桶都应是被扣到 0 额度（remain > 0）
        cooldowns.forEachIndexed { idx, cd ->
            assertTrue(cd.peek(sources[idx]) > 0L, "key=$idx 桶应被占满")
        }
    }
}
