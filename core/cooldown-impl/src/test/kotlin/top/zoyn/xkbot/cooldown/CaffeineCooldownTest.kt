package top.zoyn.xkbot.cooldown

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import top.zoyn.xkbot.api.command.cooldown.CooldownAcquireResult
import top.zoyn.xkbot.api.command.cooldown.CooldownKey
import top.zoyn.xkbot.api.command.cooldown.CooldownSpec
import top.zoyn.xkbot.api.command.cooldown.CooldownStrategy
import top.zoyn.xkbot.api.command.cooldown.UserKey
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.seconds

class CaffeineCooldownTest {

    private fun source() = ConsoleCommandSource()

    @Test
    fun `不同 key 维度互不影响`() {
        val handlerCount = AtomicInteger(0)
        val spec = CooldownSpec(
            name = "test",
            window = 1.seconds,
            capacity = 1,
            strategy = CooldownStrategy.FIXED_WINDOW,
            persistent = false,
            keyExtractor = { _ -> UserKey(handlerCount.getAndIncrement().toLong()) },
            coolingHandler = null,
        )
        val cd = CaffeineCooldown(spec)
        runBlocking {
            // 每次 keyExtractor 返回不同 key，因此都能 acquire
            repeat(5) {
                assertEquals(CooldownAcquireResult.Acquired, cd.tryAcquire(source()))
            }
        }
    }

    @Test
    fun `命中冷却调用 onCooling 并标 handled`() {
        var invoked = 0
        val spec = CooldownSpec(
            name = "t2",
            window = 1.seconds,
            capacity = 1,
            strategy = CooldownStrategy.FIXED_WINDOW,
            persistent = false,
            keyExtractor = { CooldownKey.string("fixed") },
            coolingHandler = { _, _ -> invoked++ },
        )
        val cd = CaffeineCooldown(spec)
        runBlocking {
            assertEquals(CooldownAcquireResult.Acquired, cd.tryAcquire(source()))
            val r = cd.tryAcquire(source())
            assertTrue(r is CooldownAcquireResult.Cooling)
            r as CooldownAcquireResult.Cooling
            assertTrue(r.handled)
            assertEquals(1, invoked)
        }
    }

    @Test
    fun `onCooling 抛异常时 handled 为 false`() {
        val spec = CooldownSpec(
            name = "t3",
            window = 1.seconds,
            capacity = 1,
            strategy = CooldownStrategy.FIXED_WINDOW,
            persistent = false,
            keyExtractor = { CooldownKey.string("fixed") },
            coolingHandler = { _, _ -> error("boom") },
        )
        val cd = CaffeineCooldown(spec)
        runBlocking {
            assertEquals(CooldownAcquireResult.Acquired, cd.tryAcquire(source()))
            val r = cd.tryAcquire(source()) as CooldownAcquireResult.Cooling
            assertEquals(false, r.handled)
        }
    }

    @Test
    fun `persistent 必须搭配 store 与 FIXED_WINDOW`() {
        // persistent=true + store=null
        val spec1 = CooldownSpec(
            name = "p1", window = 1.seconds, capacity = 1,
            strategy = CooldownStrategy.FIXED_WINDOW, persistent = true,
            keyExtractor = { CooldownKey.string("x") }, coolingHandler = null,
        )
        assertThrows(IllegalArgumentException::class.java) {
            CaffeineCooldown(spec1, store = null)
        }
    }

    @Test
    fun `persistent + 非 FIXED_WINDOW 在构造期抛 IllegalArgumentException`() {
        val tokenSpec = CooldownSpec(
            name = "p-token", window = 1.seconds, capacity = 1,
            strategy = CooldownStrategy.TOKEN_BUCKET, persistent = true,
            keyExtractor = { CooldownKey.string("x") }, coolingHandler = null,
        )
        val slidingSpec = CooldownSpec(
            name = "p-sliding", window = 1.seconds, capacity = 1,
            strategy = CooldownStrategy.SLIDING_WINDOW, persistent = true,
            keyExtractor = { CooldownKey.string("x") }, coolingHandler = null,
        )
        // 这里仅验证 init 校验，而非 store 行为；用一个 stub store 喂进去也不会到达 commit 路径
        // 直接 store=null 触发的是 "store missing"——为了精确验证 strategy 检查，需要一个非空 store。
        // CaffeineCooldown 构造会先校验 strategy，然后才校验 store；对 persistent=true 与非 FIXED_WINDOW，
        // 应该抛 strategy 那条信息。
        val ex1 = assertThrows(IllegalArgumentException::class.java) {
            CaffeineCooldown(tokenSpec, store = null)
        }
        assertTrue(ex1.message?.contains("FIXED_WINDOW") == true, "msg=${ex1.message}")
        val ex2 = assertThrows(IllegalArgumentException::class.java) {
            CaffeineCooldown(slidingSpec, store = null)
        }
        assertTrue(ex2.message?.contains("FIXED_WINDOW") == true, "msg=${ex2.message}")
    }

    @Test
    fun `activeEntries 列出所有剩余时间大于 0 的桶`() = runBlocking {
        val seq = AtomicInteger(1)
        val spec = CooldownSpec(
            name = "active-test",
            window = 60.seconds,
            capacity = 1,
            strategy = CooldownStrategy.FIXED_WINDOW,
            persistent = false,
            // 每次拿一个不同 user 维度，造出多个 active 桶
            keyExtractor = { _ -> UserKey(seq.getAndIncrement().toLong()) },
            coolingHandler = null,
        )
        val cd = CaffeineCooldown(spec)

        // 没 commit 之前没有 active 桶
        assertTrue(cd.activeEntries().isEmpty(), "未 commit 时应无 active entries")

        // commit 三个不同 key
        cd.commit(source())
        cd.commit(source())
        cd.commit(source())

        val entries = cd.activeEntries()
        assertEquals(3, entries.size, "应有 3 条 active entries，实际 ${entries.size}")
        // keyEncoded 形如 u:1 / u:2 / u:3，全都剩余时间 > 0
        entries.forEach { e ->
            assertTrue(e.keyEncoded.startsWith("u:"), "keyEncoded 应是 u:* 形式: ${e.keyEncoded}")
            assertTrue(e.remainMillis > 0, "剩余时间应 > 0: ${e.remainMillis}")
        }
    }

    @Test
    fun `activeEntries 过滤掉剩余时间为 0 的桶`() = runBlocking {
        val spec = CooldownSpec(
            name = "expired",
            // 1ms 窗口让桶立刻过期
            window = 1.toDuration(),
            capacity = 1,
            strategy = CooldownStrategy.FIXED_WINDOW,
            persistent = false,
            keyExtractor = { CooldownKey.string("k1") },
            coolingHandler = null,
        )
        val cd = CaffeineCooldown(spec)
        cd.commit(source())
        // 等到桶过期
        Thread.sleep(20)
        assertTrue(cd.activeEntries().isEmpty(), "桶过期后应被过滤掉")
    }

    @Test
    fun `resetKey 清掉指定桶 其它桶不受影响`() = runBlocking {
        val seq = AtomicInteger(1)
        val spec = CooldownSpec(
            name = "reset-key-test",
            window = 60.seconds,
            capacity = 1,
            strategy = CooldownStrategy.FIXED_WINDOW,
            persistent = false,
            keyExtractor = { _ -> UserKey(seq.getAndIncrement().toLong()) },
            coolingHandler = null,
        )
        val cd = CaffeineCooldown(spec)
        // 造 3 个桶：u:1 / u:2 / u:3
        cd.commit(source())
        cd.commit(source())
        cd.commit(source())
        assertEquals(3, cd.activeEntries().size)

        // 清掉 u:2
        assertTrue(cd.resetKey("u:2"), "u:2 存在应返回 true")
        val remaining = cd.activeEntries().map { it.keyEncoded }.toSet()
        assertEquals(setOf("u:1", "u:3"), remaining, "应只剩 u:1 / u:3")
    }

    @Test
    fun `resetKey 对不存在的桶返回 false`() = runBlocking {
        val spec = CooldownSpec(
            name = "reset-miss",
            window = 60.seconds,
            capacity = 1,
            strategy = CooldownStrategy.FIXED_WINDOW,
            persistent = false,
            keyExtractor = { CooldownKey.string("only") },
            coolingHandler = null,
        )
        val cd = CaffeineCooldown(spec)
        cd.commit(source())
        assertEquals(false, cd.resetKey("s:nonexistent"), "不存在的 key 应返回 false")
        // 已存在的桶仍在
        assertEquals(1, cd.activeEntries().size)
    }
}

private fun Int.toDuration() = kotlin.time.Duration.parse("${this}ms")
