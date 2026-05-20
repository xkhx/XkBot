package top.zoyn.xkbot.config

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.command.cooldown.CooldownStrategy
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * 验证 [CooldownOverrideMapper] 把 HOCON 友好版 [CooldownOverrideEntry] 转换成
 * 运行期 [top.zoyn.xkbot.api.command.cooldown.CooldownOverride] 的行为。
 */
class CooldownOverrideMapperTest {

    @Test
    fun `空字段视为不覆盖`() {
        val o = CooldownOverrideMapper.toRuntime("test", CooldownOverrideEntry())
        assertNull(o.window, "window 空串应不覆盖")
        assertNull(o.capacity, "capacity=0 应不覆盖")
        assertNull(o.persistent, "persistent null 应不覆盖")
        assertNull(o.strategy, "strategy 空串应不覆盖")
    }

    @Test
    fun `window 短格式 3s`() {
        val o = CooldownOverrideMapper.toRuntime("test", CooldownOverrideEntry(window = "3s"))
        assertEquals(3.seconds, o.window)
    }

    @Test
    fun `window 短格式 500ms`() {
        val o = CooldownOverrideMapper.toRuntime("test", CooldownOverrideEntry(window = "500ms"))
        assertEquals(500.milliseconds, o.window)
    }

    @Test
    fun `window ISO-8601 格式`() {
        val o = CooldownOverrideMapper.toRuntime("test", CooldownOverrideEntry(window = "PT2M30S"))
        assertEquals(150.seconds, o.window)
    }

    @Test
    fun `window 解析失败时静默跳过`() {
        val o = CooldownOverrideMapper.toRuntime("test", CooldownOverrideEntry(window = "garbage"))
        assertNull(o.window)
    }

    @Test
    fun `capacity 正数生效`() {
        val o = CooldownOverrideMapper.toRuntime("test", CooldownOverrideEntry(capacity = 5))
        assertEquals(5, o.capacity)
    }

    @Test
    fun `capacity 负数视为不覆盖`() {
        val o = CooldownOverrideMapper.toRuntime("test", CooldownOverrideEntry(capacity = -1))
        assertNull(o.capacity)
    }

    @Test
    fun `persistent true 生效`() {
        val o = CooldownOverrideMapper.toRuntime("test", CooldownOverrideEntry(persistent = true))
        assertEquals(true, o.persistent)
    }

    @Test
    fun `persistent false 也生效`() {
        // 显式 false 与「不覆盖」不同；entry 字段是 Boolean? 即可区分
        val o = CooldownOverrideMapper.toRuntime("test", CooldownOverrideEntry(persistent = false))
        assertEquals(false, o.persistent)
    }

    @Test
    fun `strategy fixed_window 大小写不敏感`() {
        val a = CooldownOverrideMapper.toRuntime("t1", CooldownOverrideEntry(strategy = "fixed_window")).strategy
        val b = CooldownOverrideMapper.toRuntime("t2", CooldownOverrideEntry(strategy = "FIXED_WINDOW")).strategy
        val c = CooldownOverrideMapper.toRuntime("t3", CooldownOverrideEntry(strategy = "Fixed-Window")).strategy
        assertEquals(CooldownStrategy.FIXED_WINDOW, a)
        assertEquals(CooldownStrategy.FIXED_WINDOW, b)
        assertEquals(CooldownStrategy.FIXED_WINDOW, c)
    }

    @Test
    fun `strategy token_bucket 与 sliding_window`() {
        val tb = CooldownOverrideMapper.toRuntime("t1", CooldownOverrideEntry(strategy = "token_bucket")).strategy
        val sw = CooldownOverrideMapper.toRuntime("t2", CooldownOverrideEntry(strategy = "sliding_window")).strategy
        assertEquals(CooldownStrategy.TOKEN_BUCKET, tb)
        assertEquals(CooldownStrategy.SLIDING_WINDOW, sw)
    }

    @Test
    fun `strategy 未知值静默跳过`() {
        val o = CooldownOverrideMapper.toRuntime("test", CooldownOverrideEntry(strategy = "wat"))
        assertNull(o.strategy)
    }

    @Test
    fun `toRuntimeAll 丢弃完全空的覆盖`() {
        val map = mapOf(
            "useful" to CooldownOverrideEntry(window = "3s"),
            "noop" to CooldownOverrideEntry(), // 全部缺省
        )
        val out = CooldownOverrideMapper.toRuntimeAll(map)
        assertTrue("useful" in out)
        assertTrue("noop" !in out, "全空覆盖不应进入运行期表")
    }

    @Test
    fun `toRuntimeAll 多条混合`() {
        val map = mapOf(
            "admin-ops" to CooldownOverrideEntry(window = "5s", persistent = true),
            "spam-cmd" to CooldownOverrideEntry(capacity = 3, strategy = "token_bucket"),
        )
        val out = CooldownOverrideMapper.toRuntimeAll(map)
        assertEquals(5.seconds, out["admin-ops"]?.window)
        assertEquals(true, out["admin-ops"]?.persistent)
        assertEquals(3, out["spam-cmd"]?.capacity)
        assertEquals(CooldownStrategy.TOKEN_BUCKET, out["spam-cmd"]?.strategy)
    }
}
