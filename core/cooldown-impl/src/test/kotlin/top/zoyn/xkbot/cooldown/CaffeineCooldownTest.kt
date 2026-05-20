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
}
