package top.zoyn.xkbot.web.overview

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 检查规则阈值（DESIGN §2.1，后端常量；以后可迁到 `web-console.overview` 配置节）。
 */
public object OverviewThresholds {
    /** Bot 断开超过该时长才算问题（毫秒）。 */
    public const val BOT_OFFLINE_MS: Long = 60_000L

    /** 近 1 小时插件运行异常次数。 */
    public const val RUNTIME_ERRORS_1H: Int = 5

    /** 近 1 小时 ERROR 日志条数。 */
    public const val ERROR_LOGS_1H: Long = 10L

    /** 命令派发 P95（毫秒）。 */
    public const val DISPATCH_P95_MS: Double = 50.0

    /** P95 超标需持续的时长（毫秒）。 */
    public const val DISPATCH_SUSTAIN_MS: Long = 5 * 60_000L

    /** 堆内存使用率。 */
    public const val HEAP_RATIO: Double = 0.85

    /** 数据目录所在盘最小剩余空间（字节）。 */
    public const val DISK_FREE_BYTES: Long = 1024L * 1024 * 1024

    /** 24 小时鉴权失败次数。 */
    public const val AUTH_FAIL_24H: Long = 5L
}

/** 权限后端状态。[configured] 为配置的 provider id，[active] 为实际激活的 id。 */
public data class PermissionState(
    val configured: String = "noop",
    val active: String = "noop",
    val available: Boolean = false,
)

/** 待处理申请计数。 */
public data class RequestCounts(
    val friend: Int = 0,
    val groupAdd: Int = 0,
    val groupInvite: Int = 0,
    val newestAt: Long = 0,
) {
    val total: Int get() = friend + groupAdd + groupInvite
}

/** 规则评估输入快照（纯数据，便于测试）。 */
public data class RuleInputs(
    val now: Long,
    val bots: List<OverviewBot> = emptyList(),
    val loadFailures: List<PluginFailureDto> = emptyList(),
    /** 当前已加载插件 id：决定失败条目给「重新加载」还是「加载」。 */
    val loadedPluginIds: Set<String> = emptySet(),
    val runtimeErrorsByPlugin: Map<String, Int> = emptyMap(),
    val error1h: Long = 0,
    /** 最近一次采样的派发 P95；无数据为 null。 */
    val dispatchP95Ms: Double? = null,
    /** P95 连续超标的起始时间；当前未超标为 null。 */
    val dispatchSlowSince: Long? = null,
    val heapUsedBytes: Long = 0,
    /** 堆上限；拿不到（-1）时传 0，规则不触发。 */
    val heapMaxBytes: Long = 0,
    /** 数据目录所在盘可用空间；拿不到为 null。 */
    val diskFreeBytes: Long? = null,
    val permission: PermissionState = PermissionState(),
    val requests: RequestCounts = RequestCounts(),
    val security: OverviewSecurity = OverviewSecurity(),
)

/** 规则评估结果。 */
public data class RuleOutcome(val checks: List<CheckResult>, val attention: List<AttentionItem>)

/** 单条规则的结果：检查行 + 触发的待处理条目。 */
internal typealias Eval = Pair<CheckResult, List<AttentionItem>>

/**
 * 11 条检查规则（DESIGN §2.1）。纯函数：同样的 [RuleInputs] 永远得到同样的结果。
 *
 * - 状态型问题（断连、加载失败、资源不足……）只能修复后消失
 * - 「安全事件」是事件型提醒：[OverviewSecurity.ackAt] 晚于最近一次事件时不再出现在待处理里，
 *   有新事件（lastEventAt > ackAt）才再次提醒
 */
public object OverviewRules {
    public const val BOT: String = "bot"
    public const val PLUGIN_LOAD: String = "plugin-load"
    public const val PLUGIN_RUNTIME: String = "plugin-runtime"
    public const val ERROR_LOGS: String = "error-logs"
    public const val DISPATCH: String = "dispatch"
    public const val HEAP: String = "heap"
    public const val DISK: String = "disk"
    public const val PERMISSION: String = "permission"
    public const val REQUESTS: String = "requests"
    public const val SECURITY: String = "security"
    public const val DEPLOYMENT: String = "deployment"

    private val severityRank = mapOf("danger" to 0, "warn" to 1, "info" to 2)

    public fun evaluate(input: RuleInputs): RuleOutcome {
        val results = listOf(
            bot(input), pluginLoad(input), pluginRuntime(input), errorLogs(input), dispatch(input),
            heap(input), disk(input), permission(input), requests(input), security(input), deployment(input),
        )
        val attention = results.flatMap { it.second }
            .sortedWith(compareBy<AttentionItem>({ severityRank[it.severity] ?: 9 }, { -it.at }))
        return RuleOutcome(results.map { it.first }, attention)
    }

    private typealias Eval = Pair<CheckResult, List<AttentionItem>>

    private fun check(id: String, rule: String, threshold: String, value: String, items: List<AttentionItem>): Eval =
        CheckResult(id, rule, threshold, value, triggered = items.isNotEmpty()) to items

    private fun logs(label: String = "查看日志", query: String = "level=ERROR"): AttentionAction =
        AttentionAction(label, "navigate", to = "/logs?$query")

    // ---------------- 1. Bot 连接断开 ----------------
    internal fun bot(i: RuleInputs): Eval {
        val down = i.bots.filter { b ->
            !b.connected && b.offlineSince != null && i.now - b.offlineSince >= OverviewThresholds.BOT_OFFLINE_MS
        }
        val items = down.map { b ->
            val name = b.nickname.ifBlank { if (b.selfId != 0L) b.selfId.toString() else b.sessionLabel }
            val retry = if (b.connectionType == "forward") "正向连接自动重试中" else "反向连接，等待协议端重新连入"
            val actions = buildList {
                add(logs("日志", "logger=OneBot"))
                if (b.canReconnect) add(AttentionAction("立即重连", "bot.reconnect", target = b.sessionLabel, primary = true))
            }
            AttentionItem(
                id = "bot:${if (b.selfId != 0L) b.selfId.toString() else b.sessionLabel}",
                rule = BOT,
                severity = "danger",
                title = "$name 已断开 ${formatDuration(i.now - (b.offlineSince ?: i.now))}",
                detail = "${b.sessionLabel} · $retry",
                actions = actions,
                at = b.offlineSince ?: 0,
            )
        }
        val value = if (i.bots.isEmpty()) "未配置连接" else if (down.isEmpty()) "${i.bots.size} 个连接正常" else "${down.size} 个断开"
        return check(BOT, "Bot 连接断开", "断开超过 1 分钟", value, items)
    }

    // ---------------- 2. 插件加载失败 ----------------
    internal fun pluginLoad(i: RuleInputs): Eval {
        val items = i.loadFailures.map { f ->
            val name = f.id ?: f.file
            val actions = buildList {
                if (f.id != null) {
                    add(AttentionAction("详情", "navigate", to = "/plugins?id=${f.id}"))
                    val reload = f.id in i.loadedPluginIds
                    add(
                        AttentionAction(
                            label = if (reload) "重新加载" else "加载",
                            kind = if (reload) "plugin.reload" else "plugin.load",
                            target = f.id,
                            primary = true,
                        ),
                    )
                } else {
                    add(AttentionAction("详情", "navigate", to = "/plugins"))
                }
            }
            AttentionItem(
                id = "plugin-load:${f.id ?: f.file}",
                rule = PLUGIN_LOAD,
                severity = "warn",
                title = "插件 $name 加载失败",
                detail = "${f.file} · ${f.reason}",
                actions = actions,
                at = f.at,
            )
        }
        val value = if (items.isEmpty()) "无" else "${items.size} 个失败"
        return check(PLUGIN_LOAD, "插件加载失败", "最近一次加载失败", value, items)
    }

    // ---------------- 3. 插件运行异常 ----------------
    internal fun pluginRuntime(i: RuleInputs): Eval {
        val total = i.runtimeErrorsByPlugin.values.sum()
        val items = if (total >= OverviewThresholds.RUNTIME_ERRORS_1H) {
            val top = i.runtimeErrorsByPlugin.entries.sortedByDescending { it.value }.take(3)
                .joinToString("、") { "${it.key} ${it.value} 次" }
            val single = i.runtimeErrorsByPlugin.keys.singleOrNull()?.takeIf { !it.startsWith("<") }
            listOf(
                AttentionItem(
                    id = PLUGIN_RUNTIME,
                    rule = PLUGIN_RUNTIME,
                    severity = "warn",
                    title = "近 1 小时插件运行异常 $total 次",
                    detail = top,
                    actions = listOf(
                        if (single != null) logs(query = "logger=Plugin.$single") else logs(),
                    ),
                    at = i.now,
                ),
            )
        } else {
            emptyList()
        }
        return check(PLUGIN_RUNTIME, "插件运行异常", "近 1 小时 ≥ ${OverviewThresholds.RUNTIME_ERRORS_1H} 次", "$total 次", items)
    }

    // ---------------- 4. ERROR 日志 ----------------
    internal fun errorLogs(i: RuleInputs): Eval {
        val items = if (i.error1h >= OverviewThresholds.ERROR_LOGS_1H) {
            listOf(
                AttentionItem(
                    id = ERROR_LOGS, rule = ERROR_LOGS, severity = "warn",
                    title = "近 1 小时 ERROR 日志 ${i.error1h} 条",
                    actions = listOf(logs()), at = i.now,
                ),
            )
        } else {
            emptyList()
        }
        return check(ERROR_LOGS, "ERROR 日志", "近 1 小时 ≥ ${OverviewThresholds.ERROR_LOGS_1H} 条", "${i.error1h} 条", items)
    }

    // ---------------- 5. 命令派发变慢 ----------------
    internal fun dispatch(i: RuleInputs): Eval {
        val since = i.dispatchSlowSince
        val p95 = i.dispatchP95Ms
        val slow = p95 != null && p95 > OverviewThresholds.DISPATCH_P95_MS &&
            since != null && i.now - since >= OverviewThresholds.DISPATCH_SUSTAIN_MS
        val items = if (slow) {
            listOf(
                AttentionItem(
                    id = DISPATCH, rule = DISPATCH, severity = "warn",
                    title = "命令派发变慢：P95 ${"%.1f".format(p95)} ms",
                    detail = "已持续 ${formatDuration(i.now - since!!)}，常见原因是监听器或命令里有阻塞调用",
                    actions = listOf(logs(query = "level=WARN")), at = since,
                ),
            )
        } else {
            emptyList()
        }
        val value = if (p95 == null) "暂无数据" else "P95 ${"%.1f".format(p95)} ms"
        return check(DISPATCH, "命令派发变慢", "P95 > ${OverviewThresholds.DISPATCH_P95_MS.toInt()} ms 持续 5 分钟", value, items)
    }

    // ---------------- 6. JVM 堆内存 ----------------
    internal fun heap(i: RuleInputs): Eval {
        val ratio = if (i.heapMaxBytes > 0) i.heapUsedBytes.toDouble() / i.heapMaxBytes else null
        val items = if (ratio != null && ratio > OverviewThresholds.HEAP_RATIO) {
            listOf(
                AttentionItem(
                    id = HEAP, rule = HEAP, severity = "warn",
                    title = "JVM 堆内存使用率 ${percent(ratio)}",
                    detail = "${i.heapUsedBytes / MB} / ${i.heapMaxBytes / MB} MB",
                    at = i.now,
                ),
            )
        } else {
            emptyList()
        }
        return check(HEAP, "JVM 堆内存", "使用率 > ${percent(OverviewThresholds.HEAP_RATIO)}", ratio?.let(::percent) ?: "未知", items)
    }

    // ---------------- 7. 磁盘剩余空间 ----------------
    internal fun disk(i: RuleInputs): Eval {
        val free = i.diskFreeBytes
        val items = if (free != null && free < OverviewThresholds.DISK_FREE_BYTES) {
            listOf(
                AttentionItem(
                    id = DISK, rule = DISK, severity = "danger",
                    title = "数据目录所在磁盘仅剩 ${gb(free)} GB",
                    detail = "空间耗尽会导致数据库与日志写入失败",
                    at = i.now,
                ),
            )
        } else {
            emptyList()
        }
        return check(DISK, "磁盘剩余空间", "数据目录所在盘 < 1 GB", free?.let { "${gb(it)} GB" } ?: "未知", items)
    }

    // ---------------- 8. 权限后端 ----------------
    internal fun permission(i: RuleInputs): Eval {
        val p = i.permission
        // 有意配置 noop 不算问题；配了 xkperm（或其他 provider）却不可用才算
        val wantsPermission = !p.configured.equals("noop", ignoreCase = true)
        val down = wantsPermission && !p.available
        val items = if (down) {
            listOf(
                AttentionItem(
                    id = PERMISSION, rule = PERMISSION, severity = "danger",
                    title = "权限系统未就绪",
                    detail = "当前权限后端：${p.active}；需要权限的命令只按默认值生效",
                    actions = listOf(AttentionAction("查看权限页", "navigate", to = "/permissions", primary = true)),
                    at = i.now,
                ),
            )
        } else {
            emptyList()
        }
        val value = when {
            !wantsPermission -> "未启用（noop）"
            p.available -> "已连接"
            else -> "未就绪（${p.active}）"
        }
        return check(PERMISSION, "权限后端", "权限系统未就绪", value, items)
    }

    // ---------------- 9. 待处理申请 ----------------
    internal fun requests(i: RuleInputs): Eval {
        val r = i.requests
        val items = if (r.total >= 1) {
            val parts = buildList {
                if (r.friend > 0) add("好友申请 ${r.friend}")
                if (r.groupAdd > 0) add("加群申请 ${r.groupAdd}")
                if (r.groupInvite > 0) add("入群邀请 ${r.groupInvite}")
            }
            listOf(
                AttentionItem(
                    id = REQUESTS, rule = REQUESTS, severity = "info",
                    title = "${r.total} 条申请待处理",
                    detail = parts.joinToString(" · "),
                    actions = listOf(AttentionAction("去处理", "navigate", to = "/requests", primary = true)),
                    at = r.newestAt,
                ),
            )
        } else {
            emptyList()
        }
        return check(REQUESTS, "待处理申请", "≥ 1 条", "${r.total} 条", items)
    }

    // ---------------- 10. 安全事件（可「知道了」） ----------------
    internal fun security(i: RuleInputs): Eval {
        val s = i.security
        val over = s.authFail24h >= OverviewThresholds.AUTH_FAIL_24H || s.bans24h > 0
        val acked = s.ackAt > 0 && s.ackAt >= s.lastEventAt
        val items = if (over && !acked) {
            listOf(
                AttentionItem(
                    id = SECURITY, rule = SECURITY, severity = "warn",
                    title = buildString {
                        append("24 小时内鉴权失败 ${s.authFail24h} 次")
                        if (s.bans24h > 0) append("，封禁 ${s.bans24h} 个 IP")
                    },
                    detail = when {
                        !s.lastSourceIp.isNullOrBlank() -> "最近来源 ${s.lastSourceIp}"
                        s.lastEventAt > 0 -> "最近一次 ${formatTime(s.lastEventAt)}"
                        else -> ""
                    },
                    actions = listOf(
                        AttentionAction("审计", "navigate", to = "/audit?filter=security"),
                        AttentionAction("知道了", "security.ack"),
                    ),
                    at = s.lastEventAt,
                ),
            )
        } else {
            emptyList()
        }
        val value = "失败 ${s.authFail24h} 次 · 封禁 ${s.bans24h}" + if (over && acked) "（已确认）" else ""
        return check(SECURITY, "安全事件", "24 小时鉴权失败 ≥ ${OverviewThresholds.AUTH_FAIL_24H} 次或有 IP 被封", value, items)
    }

    // ---------------- 11. 部署安全 ----------------
    internal fun deployment(i: RuleInputs): Eval {
        val s = i.security
        // admin-token 保持默认值是推荐做法（首次启动走安装码初始化），不再算隐患；
        // OverviewSecurity.defaultToken 字段仍照实返回，仅不参与判定。
        val problems = buildList {
            if (s.plainHttp24h > 0) add("24 小时内有 ${s.plainHttp24h} 次非本机明文 HTTP 访问")
            if (s.missingRealIp24h > 0) add("可信代理转发的请求有 ${s.missingRealIp24h} 次缺少真实 IP 头")
            if (s.proxiedWithoutPublicUrl) {
                add("检测到反向代理（X-Forwarded-For）但未配置 web-console.public-url，反代不透传 Host 时写操作与 WebSocket 会被 403 拒绝")
            }
        }
        val items = if (problems.isNotEmpty()) {
            listOf(
                AttentionItem(
                    id = DEPLOYMENT, rule = DEPLOYMENT, severity = "danger",
                    title = "部署存在安全隐患",
                    detail = problems.joinToString("；"),
                    actions = listOf(AttentionAction("查看配置", "navigate", to = "/config", primary = true)),
                    at = i.now,
                ),
            )
        } else {
            emptyList()
        }
        val value = if (problems.isEmpty()) "正常" else "${problems.size} 项问题"
        return check(
            DEPLOYMENT, "部署安全",
            "24 小时内有非本机明文 HTTP 请求；或可信代理请求缺少真实 IP 头；或经反代访问但未配置 public-url",
            value, items,
        )
    }

    // ---------------- 格式化 ----------------
    private const val MB = 1024L * 1024

    private fun percent(r: Double): String = "${"%.0f".format(r * 100)}%"

    private fun gb(bytes: Long): String = "%.1f".format(bytes / (1024.0 * 1024 * 1024))

    internal fun formatDuration(ms: Long): String {
        val minutes = (ms / 60_000L).coerceAtLeast(0)
        return when {
            minutes < 1 -> "不到 1 分钟"
            minutes < 60 -> "$minutes 分钟"
            minutes < 24 * 60 -> "${minutes / 60} 小时${if (minutes % 60 > 0) " ${minutes % 60} 分钟" else ""}"
            else -> "${minutes / (24 * 60)} 天"
        }
    }

    private val timeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())

    private fun formatTime(ms: Long): String = timeFormatter.format(Instant.ofEpochMilli(ms))
}
