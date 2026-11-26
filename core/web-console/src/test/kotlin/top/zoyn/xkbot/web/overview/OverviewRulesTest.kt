package top.zoyn.xkbot.web.overview

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * DESIGN §2.1 的 11 条检查规则：每条规则一个「触发」和一个「恢复」用例。
 *
 * 基线 [healthy] 下所有规则都不触发；每个用例只改动与该规则相关的输入。
 */
class OverviewRulesTest {

    private val now = 1_800_000_000_000L
    private val gib = 1024L * 1024 * 1024

    private val onlineBot = OverviewBot(
        selfId = 3000100001, nickname = "小星", connected = true,
        sessionLabel = "forward:ws://127.0.0.1:3001", connectionType = "forward", canReconnect = true,
    )

    private val healthy = RuleInputs(
        now = now,
        bots = listOf(onlineBot),
        heapUsedBytes = 400L * 1024 * 1024,
        heapMaxBytes = 1024L * 1024 * 1024,
        diskFreeBytes = 50 * gib,
        permission = PermissionState(configured = "xkperm", active = "xkperm", available = true),
    )

    private fun eval(i: RuleInputs) = OverviewRules.evaluate(i)

    private fun check(i: RuleInputs, id: String): CheckResult = eval(i).checks.single { it.id == id }

    private fun items(i: RuleInputs, rule: String): List<AttentionItem> = eval(i).attention.filter { it.rule == rule }

    private fun assertTriggered(i: RuleInputs, rule: String): List<AttentionItem> {
        assertTrue(check(i, rule).triggered, "规则 $rule 应触发")
        val found = items(i, rule)
        assertTrue(found.isNotEmpty(), "规则 $rule 应产生待处理条目")
        assertEquals(listOf(rule), eval(i).attention.map { it.rule }.distinct(), "只应有 $rule 触发")
        return found
    }

    private fun assertRecovered(i: RuleInputs, rule: String) {
        assertFalse(check(i, rule).triggered, "规则 $rule 不应触发")
        assertTrue(eval(i).attention.isEmpty(), "恢复后待处理应为空: ${eval(i).attention}")
    }

    @Test
    fun `基线下 11 条规则齐全且全部未触发`() {
        val out = eval(healthy)
        assertEquals(11, out.checks.size)
        assertEquals(11, out.checks.map { it.id }.toSet().size)
        assertTrue(out.checks.none { it.triggered })
        assertTrue(out.attention.isEmpty())
    }

    // 1. Bot 连接断开
    @Test
    fun `bot 断开超过 1 分钟触发 正向连接带立即重连`() {
        val down = onlineBot.copy(connected = false, offlineSince = now - 32 * 60_000L)
        val item = assertTriggered(healthy.copy(bots = listOf(down)), OverviewRules.BOT).single()
        assertEquals("danger", item.severity)
        assertEquals("bot:3000100001", item.id)
        assertTrue(item.title.contains("32 分钟"), item.title)
        val reconnect = item.actions.single { it.kind == "bot.reconnect" }
        assertEquals(down.sessionLabel, reconnect.target)
        assertTrue(reconnect.primary)

        val reverse = down.copy(connectionType = "reverse", canReconnect = false)
        val rItem = items(healthy.copy(bots = listOf(reverse)), OverviewRules.BOT).single()
        assertTrue(rItem.actions.none { it.kind == "bot.reconnect" }, "反向连接不提供重连")
    }

    @Test
    fun `bot 恢复连接或断开不足 1 分钟不触发`() {
        assertRecovered(healthy, OverviewRules.BOT)
        val brief = onlineBot.copy(connected = false, offlineSince = now - 30_000L)
        assertRecovered(healthy.copy(bots = listOf(brief)), OverviewRules.BOT)
    }

    // 2. 插件加载失败
    @Test
    fun `插件加载失败触发 未加载给加载 已加载给重新加载`() {
        val f = PluginFailureDto(id = "gacha", file = "gacha-1.0.jar", reason = "缺少依赖: base", at = now - 1000)
        val item = assertTriggered(healthy.copy(loadFailures = listOf(f)), OverviewRules.PLUGIN_LOAD).single()
        assertEquals("warn", item.severity)
        assertEquals("plugin.load", item.actions.single { it.primary }.kind)
        assertEquals("gacha", item.actions.single { it.primary }.target)

        val loaded = items(healthy.copy(loadFailures = listOf(f), loadedPluginIds = setOf("gacha")), OverviewRules.PLUGIN_LOAD)
        assertEquals("plugin.reload", loaded.single().actions.single { it.primary }.kind)
    }

    @Test
    fun `插件加载成功清除记录后恢复`() {
        assertRecovered(healthy.copy(loadFailures = emptyList()), OverviewRules.PLUGIN_LOAD)
    }

    // 3. 插件运行异常
    @Test
    fun `插件运行异常近 1 小时达到 5 次触发`() {
        val i = healthy.copy(runtimeErrorsByPlugin = mapOf("signin" to 4, "<listener>" to 1))
        val item = assertTriggered(i, OverviewRules.PLUGIN_RUNTIME).single()
        assertTrue(item.title.contains("5"), item.title)
        assertTrue(item.detail.contains("signin 4 次"), item.detail)
    }

    @Test
    fun `插件运行异常少于 5 次恢复`() {
        assertRecovered(healthy.copy(runtimeErrorsByPlugin = mapOf("signin" to 4)), OverviewRules.PLUGIN_RUNTIME)
    }

    // 4. ERROR 日志
    @Test
    fun `ERROR 日志近 1 小时达到 10 条触发`() {
        val item = assertTriggered(healthy.copy(error1h = 10), OverviewRules.ERROR_LOGS).single()
        assertEquals("navigate", item.actions.single().kind)
    }

    @Test
    fun `ERROR 日志少于 10 条恢复`() {
        assertRecovered(healthy.copy(error1h = 9), OverviewRules.ERROR_LOGS)
    }

    // 5. 命令派发变慢
    @Test
    fun `派发 P95 超过 50ms 持续 5 分钟触发`() {
        val i = healthy.copy(dispatchP95Ms = 80.0, dispatchSlowSince = now - 5 * 60_000L)
        assertTriggered(i, OverviewRules.DISPATCH)
    }

    @Test
    fun `派发 P95 回落或超标不足 5 分钟恢复`() {
        assertRecovered(healthy.copy(dispatchP95Ms = 80.0, dispatchSlowSince = now - 4 * 60_000L), OverviewRules.DISPATCH)
        assertRecovered(healthy.copy(dispatchP95Ms = 12.0, dispatchSlowSince = null), OverviewRules.DISPATCH)
    }

    // 6. JVM 堆内存
    @Test
    fun `堆使用率超过 85 percent 触发`() {
        assertTriggered(healthy.copy(heapUsedBytes = 900L * 1024 * 1024), OverviewRules.HEAP)
    }

    @Test
    fun `堆使用率回落恢复 上限未知不触发`() {
        assertRecovered(healthy.copy(heapUsedBytes = 800L * 1024 * 1024), OverviewRules.HEAP)
        assertRecovered(healthy.copy(heapUsedBytes = 900L * 1024 * 1024, heapMaxBytes = 0), OverviewRules.HEAP)
    }

    // 7. 磁盘剩余空间
    @Test
    fun `磁盘剩余不足 1GB 触发危险`() {
        val item = assertTriggered(healthy.copy(diskFreeBytes = gib / 2), OverviewRules.DISK).single()
        assertEquals("danger", item.severity)
    }

    @Test
    fun `磁盘空间恢复到 1GB 以上恢复`() {
        assertRecovered(healthy.copy(diskFreeBytes = 2 * gib), OverviewRules.DISK)
    }

    // 8. 权限后端
    @Test
    fun `配置 xkperm 但未就绪触发危险`() {
        val i = healthy.copy(permission = PermissionState(configured = "xkperm", active = "noop", available = false))
        val item = assertTriggered(i, OverviewRules.PERMISSION).single()
        assertEquals("/permissions", item.actions.single().to)
    }

    @Test
    fun `权限系统就绪或有意配置 noop 时恢复`() {
        assertRecovered(healthy, OverviewRules.PERMISSION)
        assertRecovered(healthy.copy(permission = PermissionState("noop", "noop", false)), OverviewRules.PERMISSION)
    }

    // 9. 待处理申请
    @Test
    fun `有 1 条以上申请触发提示`() {
        val i = healthy.copy(requests = RequestCounts(friend = 2, groupInvite = 1, newestAt = now))
        val item = assertTriggered(i, OverviewRules.REQUESTS).single()
        assertEquals("info", item.severity)
        assertTrue(item.title.contains("3"), item.title)
    }

    @Test
    fun `申请处理完恢复`() {
        assertRecovered(healthy.copy(requests = RequestCounts()), OverviewRules.REQUESTS)
    }

    // 10. 安全事件
    @Test
    fun `24 小时鉴权失败 5 次或有 IP 被封触发 带知道了`() {
        val i = healthy.copy(security = OverviewSecurity(authFail24h = 5, lastEventAt = now - 1000))
        val item = assertTriggered(i, OverviewRules.SECURITY).single()
        assertTrue(item.actions.any { it.kind == "security.ack" })
        assertTriggered(healthy.copy(security = OverviewSecurity(bans24h = 1, lastEventAt = now)), OverviewRules.SECURITY)
    }

    @Test
    fun `安全事件 知道了之后恢复 有新事件再提醒`() {
        val acked = OverviewSecurity(authFail24h = 7, lastEventAt = now - 5000, ackAt = now - 1000)
        assertRecovered(healthy.copy(security = acked), OverviewRules.SECURITY)
        assertTrue(check(healthy.copy(security = acked), OverviewRules.SECURITY).value.contains("已确认"))
        // 确认后又出现新事件
        val again = acked.copy(lastEventAt = now)
        assertTriggered(healthy.copy(security = again), OverviewRules.SECURITY)
        // 次数回落也恢复
        assertRecovered(healthy.copy(security = OverviewSecurity(authFail24h = 4, lastEventAt = now)), OverviewRules.SECURITY)
    }

    @Test
    fun `安全待处理项 detail 写最近来源 IP`() {
        val withIp = OverviewSecurity(authFail24h = 6, lastEventAt = now - 1000, lastSourceIp = "203.0.113.9")
        assertEquals("最近来源 203.0.113.9", assertTriggered(healthy.copy(security = withIp), OverviewRules.SECURITY).single().detail)
        // 没有来源 IP 时退回到时间
        val noIp = withIp.copy(lastSourceIp = null)
        assertTrue(assertTriggered(healthy.copy(security = noIp), OverviewRules.SECURITY).single().detail.startsWith("最近一次 "))
    }

    // ---------------- 访问链路 ----------------

    @Test
    fun `访问链路 公网地址 反向代理 监听地址`() {
        assertEquals(
            listOf("bot.example.com", "反向代理（127.0.0.1, 10.0.0.0/8）", "127.0.0.1:8080"),
            accessChainOf("https://bot.example.com/console", listOf("127.0.0.1", " 10.0.0.0/8 ", ""), "127.0.0.1:8080"),
        )
    }

    @Test
    fun `访问链路 缺项时省略`() {
        assertEquals(listOf("0.0.0.0:8080"), accessChainOf("", emptyList(), "0.0.0.0:8080"))
        assertEquals(listOf("反向代理（::1）", "127.0.0.1:8080"), accessChainOf("  ", listOf("::1"), "127.0.0.1:8080"))
        // publicUrl 解析不出 host 时用原值
        assertEquals(listOf("bot.local", "127.0.0.1:8080"), accessChainOf("bot.local", emptyList(), "127.0.0.1:8080"))
        assertEquals(emptyList<String>(), accessChainOf("", emptyList(), ""))
    }

    @Test
    fun `总览快照填充 proxyChain 与 lastSourceIp`() {
        val source = object : OverviewSource {
            override fun env() = OverviewEnv(
                publicUrl = "https://bot.example.com", trustedProxies = listOf("127.0.0.1"), listen = "127.0.0.1:8080",
            )
        }
        val svc = OverviewService(source = source, clock = { now })
        svc.securityStats.observe(
            top.zoyn.xkbot.web.service.AuditEntry(1, now, "web", "auth.fail", "/api/x from 198.51.100.7", false),
        )
        val dto = svc.snapshot()
        assertEquals(listOf("bot.example.com", "反向代理（127.0.0.1）", "127.0.0.1:8080"), dto.env.proxyChain)
        assertEquals("198.51.100.7", dto.security.lastSourceIp)
    }

    // 11. 部署安全
    @Test
    fun `明文访问 缺真实 IP 头任一项触发危险`() {
        for (s in listOf(
            OverviewSecurity(plainHttp24h = 3),
            OverviewSecurity(missingRealIp24h = 1),
        )) {
            val item = assertTriggered(healthy.copy(security = s), OverviewRules.DEPLOYMENT).single()
            assertEquals("danger", item.severity)
        }
    }

    @Test
    fun `经反代访问但未配置 public-url 触发部署提示`() {
        val item = assertTriggered(
            healthy.copy(security = OverviewSecurity(proxiedWithoutPublicUrl = true)),
            OverviewRules.DEPLOYMENT,
        ).single()
        assertEquals("danger", item.severity)
        assertTrue(item.detail.contains("web-console.public-url"), item.detail)
    }

    @Test
    fun `admin-token 保持默认值不再算部署隐患`() {
        // 默认值会走安装码初始化，是推荐做法
        assertRecovered(healthy.copy(security = OverviewSecurity(defaultToken = true)), OverviewRules.DEPLOYMENT)
    }

    @Test
    fun `部署问题修复后恢复`() {
        assertRecovered(healthy.copy(security = OverviewSecurity()), OverviewRules.DEPLOYMENT)
    }

    @Test
    fun `待处理按 danger warn info 排序 同级按时间倒序`() {
        val i = healthy.copy(
            bots = listOf(onlineBot.copy(connected = false, offlineSince = now - 10 * 60_000L)),
            loadFailures = listOf(
                PluginFailureDto("a", "a.jar", "x", at = now - 2000),
                PluginFailureDto("b", "b.jar", "x", at = now - 1000),
            ),
            requests = RequestCounts(friend = 1, newestAt = now),
            diskFreeBytes = gib / 4,
        )
        val ids = eval(i).attention.map { it.id }
        assertEquals("info", eval(i).attention.last().severity)
        assertEquals(listOf("disk", "bot:3000100001", "plugin-load:b", "plugin-load:a", "requests"), ids)
    }
}
