package top.zoyn.xkbot.web.service

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import top.zoyn.xkbot.api.bot.BotActionException
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.web.overview.LatencyWatch
import java.time.ZoneId

class OverviewStatsTest {

    private var now = 1_800_000_000_000L
    private val clock = { now }

    private fun req(id: String, bot: Long = 1, at: Long = now, kind: String = PendingRequestDto.KIND_FRIEND) =
        PendingRequestDto(id = id, kind = kind, botId = bot, userId = 42, at = at)

    // ---------------- RequestStore ----------------

    @Test
    fun `申请按 flag 去重 并通知待处理数量`() {
        val changes = mutableListOf<Int>()
        val store = RequestStore(clock = clock, onChanged = { changes += it })
        assertTrue(store.add(req("f1")))
        assertFalse(store.add(req("f1").copy(comment = "重复")))
        assertTrue(store.add(req("f2", at = now + 1)))
        assertEquals(listOf("f2", "f1"), store.list().map { it.id }, "按 at 倒序")
        assertEquals("", store.get("f1")!!.comment, "保留首条")
        store.remove("f1")
        assertEquals(listOf(1, 2, 1), changes)
    }

    @Test
    fun `申请超过 3 天自动过期`() {
        val changes = mutableListOf<Int>()
        val store = RequestStore(clock = clock, onChanged = { changes += it })
        store.add(req("old", at = now))
        now += 3L * 24 * 3600 * 1000 + 1
        assertTrue(store.list().isEmpty())
        assertNull(store.get("old"))
        assertEquals(listOf(1, 0), changes, "过期清理也通知")
    }

    @Test
    fun `每个 Bot 最多 200 条 超出丢最旧 其它 Bot 不受影响`() {
        val store = RequestStore(clock = clock)
        store.add(req("other", bot = 2, at = now - 10))
        for (n in 0 until 201) store.add(req("r$n", bot = 1, at = now + n))
        assertEquals(200, store.list().count { it.botId == 1L })
        assertNull(store.get("r0"), "最旧的被丢弃")
        assertTrue(store.get("other") != null)
    }

    // ---------------- RequestService ----------------

    private class FakeClient(val fail: Boolean) : BotClient {
        val calls = mutableListOf<String>()
        override suspend fun sendPrivateMessage(userId: Long, message: Message) = MessageReceipt()
        override suspend fun sendGroupMessage(groupId: Long, message: Message) = MessageReceipt()
        override suspend fun handleFriendRequest(flag: String, approve: Boolean, remark: String?) {
            calls += "friend:$flag:$approve:$remark"
            if (fail) throw BotActionException("flag 已过期", action = "set_friend_add_request")
        }
        override suspend fun handleGroupRequest(flag: String, subType: String, approve: Boolean, reason: String?) {
            calls += "group:$flag:$subType:$approve:$reason"
            if (fail) throw BotActionException("失败")
        }
    }

    @Test
    fun `处理成功移出存储并写审计 失败保留条目`() = runBlocking {
        val audit = AuditLogService()
        val store = RequestStore(clock = clock)
        store.add(req("ok"))
        store.add(req("g", kind = PendingRequestDto.KIND_GROUP_INVITE).copy(groupId = 9, subType = "invite"))
        store.add(req("bad", bot = 2))
        val good = FakeClient(fail = false)
        val bad = FakeClient(fail = true)
        val svc = RequestService(store, { id -> if (id == 1L) good else bad }, audit)

        val r1 = svc.handle("ok", HandleRequestBody(approve = true, remark = "老朋友"), actor = "admin")
        assertEquals(HandleRequestResult(true, "已同意"), r1)
        val r2 = svc.handle("g", HandleRequestBody(approve = false, reason = "不加"), actor = "admin")
        assertTrue(r2.ok)
        assertEquals(listOf("friend:ok:true:老朋友", "group:g:invite:false:不加"), good.calls)

        val r3 = svc.handle("bad", HandleRequestBody(approve = true))
        assertFalse(r3.ok)
        assertTrue(r3.message.contains("flag 已过期"), r3.message)
        assertEquals(listOf("bad"), store.list().map { it.id }, "失败保留")

        val entries = audit.snapshot()
        assertEquals(listOf("request.friend", "request.group", "request.friend"), entries.reversed().map { it.type })
        assertEquals("admin", entries.last().actor)
        assertTrue(entries.first { it.type == "request.group" }.target.contains("group=9"))
    }

    @Test
    fun `Bot 不在线返回失败 批量统计成功与失败数`() = runBlocking {
        val store = RequestStore(clock = clock)
        store.add(req("a"))
        store.add(req("b"))
        store.add(req("c", bot = 3))
        val svc = RequestService(store, { id -> if (id == 1L) FakeClient(false) else null })
        val r = svc.batch(BatchRequestBody(ids = listOf("a", "b", "c", "missing"), approve = true))
        assertEquals(2, r.done)
        assertEquals(2, r.failed)
        assertFalse(r.ok)
        assertTrue(r.message.contains("不在线"), r.message)
        assertEquals(listOf("c"), store.list().map { it.id })
    }

    // ---------------- LatencyWatch ----------------

    @Test
    fun `派发延迟持续超标记录起点 回落或窗口陈旧清除`() {
        val w = LatencyWatch(clock = clock)
        w.sample(80.0, 1)
        val since = w.slowSince
        assertEquals(now, since)
        now += 60_000
        w.sample(90.0, 2)
        assertEquals(since, w.slowSince, "持续超标不重置起点")
        w.sample(10.0, 3)
        assertNull(w.slowSince, "回落清除")

        w.sample(80.0, 4)
        now += LatencyWatch.IDLE_RESET_MS + 1
        w.sample(80.0, 4)
        assertNull(w.slowSince, "长时间无新派发视为陈旧")
    }

    // ---------------- SecurityStats / MinuteCounter / MessageCounters ----------------

    private fun entry(type: String, at: Long = now) = AuditEntry(1, at, "web", type, "t", false)

    @Test
    fun `安全统计只计鉴权失败与封禁 24 小时外不计`() {
        val s = SecurityStats(clock)
        s.observe(entry("auth.fail"))
        s.observe(entry("account.login.fail"))
        s.observe(entry("auth.ban"))
        s.observe(entry("plugin.load"))
        assertEquals(2, s.authFail24h)
        assertEquals(1, s.bans24h)
        assertEquals(now, s.lastEventAt)
        assertEquals(now, s.ack())
        now += 24 * 3600 * 1000L
        assertEquals(0, s.authFail24h)
    }

    @Test
    fun `安全统计记录最近一次鉴权失败的来源 IP`() {
        val s = SecurityStats(clock)
        assertNull(s.lastSourceIp)
        s.observe(AuditEntry(1, now - 2000, "web", "auth.fail", "/api/overview from 10.0.0.1", false))
        assertEquals("10.0.0.1", s.lastSourceIp)
        s.observe(AuditEntry(2, now - 1000, "web", "account.login.fail", "user=admin from=203.0.113.9", false))
        assertEquals("203.0.113.9", s.lastSourceIp)
        // 乱序到达的旧事件不覆盖
        s.observe(AuditEntry(3, now - 5000, "web", "auth.fail", "/api/x from 10.0.0.2", false))
        assertEquals("203.0.113.9", s.lastSourceIp)
        // 封禁、无关事件不改来源
        s.observe(AuditEntry(4, now, "web", "auth.ban", "ip=1.1.1.1", false))
        s.observe(AuditEntry(5, now, "web", "plugin.load", "x from 9.9.9.9", true))
        assertEquals("203.0.113.9", s.lastSourceIp)
    }

    @Test
    fun `解析审计 target 中的来源 IP`() {
        assertEquals("1.2.3.4", SecurityStats.sourceIpOf("/api/x from 1.2.3.4"))
        assertEquals("::1", SecurityStats.sourceIpOf("/ws/logs from ::1"))
        assertEquals("5.6.7.8", SecurityStats.sourceIpOf("user=bob from=5.6.7.8"))
        // 用户名里夹带 from= 时取末尾那个
        assertEquals("5.6.7.8", SecurityStats.sourceIpOf("user=from=evil from=5.6.7.8"))
        assertNull(SecurityStats.sourceIpOf("ip=1.2.3.4"))
        assertNull(SecurityStats.sourceIpOf(""))
    }

    @Test
    fun `冷却窗口展示字符串`() {
        assertEquals("", formatCooldownWindow(0))
        assertEquals("500ms", formatCooldownWindow(500))
        assertEquals("1.5s", formatCooldownWindow(1500))
        assertEquals("30s", formatCooldownWindow(30_000))
        assertEquals("1m30s", formatCooldownWindow(90_000))
        assertEquals("1d2h", formatCooldownWindow(26 * 3600_000L))
    }

    @Test
    fun `分钟计数器只汇总窗口内的桶`() {
        val c = MinuteCounter(60, clock)
        c.increment()
        c.increment(now - 30 * 60_000L)
        c.increment(now - 61 * 60_000L)
        assertEquals(2, c.sum())
        now += 31 * 60_000L
        assertEquals(1, c.sum())
    }

    @Test
    fun `日志级别计数 与插件异常按 id 统计`() {
        val l = LogLevelStats(clock)
        l.record("WARN", now); l.record("ERROR", now); l.record("ERROR", now); l.record("INFO", now)
        assertEquals(1, l.warn1h)
        assertEquals(2, l.error1h)

        val p = PluginErrorStats(clock)
        p.record("signin"); p.record("signin"); p.record("<listener>")
        assertEquals(mapOf("signin" to 2, "<listener>" to 1), p.byPlugin1h())
        assertEquals(3, p.total1h())
    }

    @Test
    fun `消息计数按 Bot 统计 本地时区 0 点清零`() {
        val zone = ZoneId.of("Asia/Shanghai")
        // 2027-01-15 23:59:00 +08:00
        now = java.time.ZonedDateTime.of(2027, 1, 15, 23, 59, 0, 0, zone).toInstant().toEpochMilli()
        val m = MessageCounters(clock, zone)
        m.recordIn(1); m.recordIn(1); m.recordOut(1, ok = true); m.recordOut(1, ok = false); m.recordIn(2)
        assertEquals(MessageCounters.Counts(2, 1, 1), m.snapshot(1))
        assertEquals(MessageCounters.Counts(1, 0, 0), m.snapshot(2))
        now += 2 * 60_000L
        assertEquals(MessageCounters.Counts(), m.snapshot(1), "跨过 0 点清零")
    }
}
