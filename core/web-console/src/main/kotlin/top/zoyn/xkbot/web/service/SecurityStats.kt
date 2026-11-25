package top.zoyn.xkbot.web.service

/**
 * 安全事件统计（总览 `security` 段与「安全事件」检查规则）。
 *
 * 数据来自审计流：[observe] 由 Web 控制台挂在 [AuditLogService.addListener] 上。
 * - `auth.fail`、`account.login.fail` → 鉴权失败（24 小时滑动窗口）
 * - `auth.ban` → IP 封禁（24 小时滑动窗口）
 * - [lastEventAt]：上述事件最近一次发生的时间
 * - [lastSourceIp]：最近一次鉴权失败的来源 IP（从审计 target 解析，解析不出为 null）
 * - [ackAt]：管理员点「知道了」的时间，只存内存，重启丢失
 *
 * 注意：`auth.fail` 审计本身已按 (ip, path, 原因) 做 60 秒降噪，因此这里的次数是降噪后的次数。
 */
public class SecurityStats(private val clock: () -> Long = System::currentTimeMillis) {
    private val authFail = MinuteCounter(24 * 60, clock)
    private val bans = MinuteCounter(24 * 60, clock)

    @Volatile
    public var lastEventAt: Long = 0L
        private set

    @Volatile
    public var ackAt: Long = 0L
        private set

    @Volatile
    public var lastSourceIp: String? = null
        private set

    /** [lastSourceIp] 对应的事件时间，用于丢弃乱序到达的旧事件。 */
    private var lastSourceAt: Long = 0L

    public fun observe(entry: AuditEntry) {
        when (entry.type) {
            "auth.fail", "account.login.fail" -> {
                authFail.increment(entry.timeMs)
                val ip = sourceIpOf(entry.target)
                if (ip != null) {
                    synchronized(this) {
                        if (entry.timeMs >= lastSourceAt) {
                            lastSourceAt = entry.timeMs
                            lastSourceIp = ip
                        }
                    }
                }
            }
            "auth.ban" -> bans.increment(entry.timeMs)
            else -> return
        }
        if (entry.timeMs > lastEventAt) lastEventAt = entry.timeMs
    }

    /** 「知道了」：记录确认时间并返回。 */
    public fun ack(): Long = clock().also { ackAt = it }

    public val authFail24h: Long get() = authFail.sum()
    public val bans24h: Long get() = bans.sum()

    public companion object {
        private val LOGIN_FAIL = Regex("""(?:^|\s)from=(\S+)""")
        private val TOKEN_FAIL = Regex("""\sfrom\s+(\S+)\s*$""")

        /**
         * 从鉴权失败审计的 target 里取来源 IP：
         * - Token 鉴权失败：`"<path> from <ip>"`（WebConsoleServer）
         * - 账号登录失败：`"user=<name> from=<ip>"`（AuthRoutes）
         *
         * 都不匹配时返回 null。
         */
        public fun sourceIpOf(target: String): String? {
            // 来源 IP 总在末尾；用户名可能夹带 "from="，所以取最后一个匹配
            val m = LOGIN_FAIL.findAll(target).lastOrNull() ?: TOKEN_FAIL.find(target) ?: return null
            return m.groupValues[1].takeIf { it.isNotBlank() }
        }
    }
}

/**
 * 每个 Bot 当日的收 / 发 / 失败消息数（服务器本地时区 0 点清零）。
 *
 * - 收：app 侧订阅 `GroupMessageEvent` / `PrivateMessageEvent` 后调用 [recordIn]
 * - 发：协议层发送观察回调调用 [recordOut]；成功计入 out，失败（含 `BotActionException`）计入 failed
 */
public class MessageCounters(
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
) {
    /** 当日计数快照。 */
    public data class Counts(val messagesIn: Long = 0, val messagesOut: Long = 0, val messagesFailed: Long = 0)

    private class Cell {
        val messagesIn = java.util.concurrent.atomic.AtomicLong()
        val out = java.util.concurrent.atomic.AtomicLong()
        val failed = java.util.concurrent.atomic.AtomicLong()
    }

    private val cells = java.util.concurrent.ConcurrentHashMap<Long, Cell>()

    @Volatile
    private var day: java.time.LocalDate = today()

    private fun today(): java.time.LocalDate =
        java.time.Instant.ofEpochMilli(clock()).atZone(zone).toLocalDate()

    private fun rollover() {
        val now = today()
        if (now != day) {
            synchronized(this) {
                if (now != day) {
                    cells.clear()
                    day = now
                }
            }
        }
    }

    private fun cell(botId: Long): Cell {
        rollover()
        return cells.computeIfAbsent(botId) { Cell() }
    }

    public fun recordIn(botId: Long) {
        cell(botId).messagesIn.incrementAndGet()
    }

    public fun recordOut(botId: Long, ok: Boolean) {
        val c = cell(botId)
        if (ok) c.out.incrementAndGet() else c.failed.incrementAndGet()
    }

    public fun snapshot(botId: Long): Counts {
        rollover()
        val c = cells[botId] ?: return Counts()
        return Counts(c.messagesIn.get(), c.out.get(), c.failed.get())
    }
}
