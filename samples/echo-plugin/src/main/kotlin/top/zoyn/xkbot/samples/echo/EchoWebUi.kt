package top.zoyn.xkbot.samples.echo

import top.zoyn.xkbot.api.web.ActionResult
import top.zoyn.xkbot.api.web.ActionTone
import top.zoyn.xkbot.api.web.Align
import top.zoyn.xkbot.api.web.FieldOption
import top.zoyn.xkbot.api.web.FormBuilder
import top.zoyn.xkbot.api.web.ServerTable
import top.zoyn.xkbot.api.web.Tone
import top.zoyn.xkbot.api.web.ValueFormat
import top.zoyn.xkbot.api.web.WidgetSize
import top.zoyn.xkbot.api.web.WebBadRequestException
import top.zoyn.xkbot.api.web.body
import top.zoyn.xkbot.api.web.queryInt
import top.zoyn.xkbot.api.web.queryLong
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicLong

/**
 * echo 插件的 Web 控制台页面（Tier 1 声明式，DESIGN §3.8）。
 *
 * - 页面 `dashboard`（`/p/echo/dashboard`）：指标卡、历史图表、URL 筛选的服务端回显表格、详情 Drawer、标签编辑 Dialog
 * - 表格演示多选批量清理，Dialog 演示依赖消息来源的动态标签选项
 * - 小组件 `pings`：总览上的 /ping 次数
 *
 * 所有注册都在 webUi {} 里，插件禁用时自动注销；Web 控制台未启用时是 no-op。
 */
internal class EchoWebStats {
    /** 小时（epoch hour）→ /ping 次数，只保留最近 24 小时。 */
    private val hourly = ConcurrentHashMap<Long, Int>()
    private val recent = ConcurrentLinkedDeque<Map<String, Any?>>()
    private val recentIds = AtomicLong(System.currentTimeMillis())

    fun recordPing(now: Long = System.currentTimeMillis()) {
        val hour = now / 3_600_000
        hourly.merge(hour, 1, Int::plus)
        hourly.keys.removeIf { it < hour - 24 }
    }

    fun recordSay(sender: String, text: String, scope: String, now: Long = System.currentTimeMillis()) {
        val tag = when (scope) {
            "group" -> "问答"
            "private" -> "咨询"
            else -> "系统"
        }
        recent.addFirst(
            mapOf(
                "id" to recentIds.incrementAndGet(),
                "at" to now,
                "scope" to scope,
                "tag" to tag,
                "sender" to sender,
                "text" to text,
                "length" to text.length,
            ),
        )
        while (recent.size > 50) recent.pollLast()
    }

    /** 最近 [hours] 小时（含当前）每小时的 /ping 次数，`label` 为 `HH:00`。 */
    fun history(hours: Int, now: Long = System.currentTimeMillis()): List<Map<String, Any>> {
        val current = now / 3_600_000
        return (hours - 1 downTo 0).map { back ->
            val hour = current - back
            val time = LocalDateTime.ofEpochSecond(hour * 3600, 0, ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(hour * 3600)))
            mapOf("label" to "%02d:00".format(time.hour), "value" to (hourly[hour] ?: 0))
        }
    }

    fun recent(): List<Map<String, Any?>> = recent.toList()

    fun recentPage(
        keyword: String,
        scope: String,
        page: Int,
        pageSize: Int,
        sort: String,
        sortDir: String,
    ): Map<String, Any> {
        val needle = keyword.trim().lowercase()
        val filtered = recent().filter { row ->
            (scope.isBlank() || scope == "all" || row["scope"] == scope) &&
                (needle.isEmpty() || "${row["sender"]} ${row["text"]} ${row["tag"]}".lowercase().contains(needle))
        }
        val comparator: Comparator<Map<String, Any?>> = when (sort) {
            "sender" -> compareBy { it["sender"]?.toString().orEmpty().lowercase() }
            "length" -> compareBy { (it["length"] as? Number)?.toInt() ?: 0 }
            "scope" -> compareBy { it["scope"]?.toString().orEmpty() }
            "tag" -> compareBy { it["tag"]?.toString().orEmpty() }
            "text" -> compareBy { it["text"]?.toString().orEmpty().lowercase() }
            else -> compareBy { (it["at"] as? Number)?.toLong() ?: 0L }
        }
        val sorted = filtered.sortedWith(comparator).let { if (sortDir == "asc") it else it.asReversed() }
        val total = sorted.size
        val safePageSize = pageSize.coerceIn(1, 50)
        val lastPage = maxOf(1, (total + safePageSize - 1) / safePageSize)
        val safePage = page.coerceIn(1, lastPage)
        return mapOf("items" to sorted.drop((safePage - 1) * safePageSize).take(safePageSize), "total" to total)
    }

    fun findRecent(id: Long): Map<String, Any?>? = recent.firstOrNull { (it["id"] as? Number)?.toLong() == id }

    fun updateRecentTag(id: Long, scope: String, tag: String): Boolean {
        val current = findRecent(id) ?: return false
        val updated = current + mapOf("scope" to scope, "tag" to tag)
        if (!recent.remove(current)) return false
        recent.addFirst(updated)
        return true
    }

    fun removeRecent(ids: Set<Long>): Int {
        if (ids.isEmpty()) return 0
        val before = recent.size
        recent.removeIf { row -> (row["id"] as? Number)?.toLong() in ids }
        return before - recent.size
    }

    fun clearRecent() = recent.clear()
}

/** 与 EchoPlugin 共用的 KV 键（/ping 累计次数）。 */
private const val KV_PING_COUNT = "echo:ping-count"

private suspend fun EchoPlugin.readPingCountKv(): Long =
    context.storage.kv().get(KV_PING_COUNT)?.let { String(it).toLongOrNull() } ?: 0L

/** Web 页面的数据源 / 动作 / 页面 / 小组件注册（在 EchoPlugin.onEnable 中调用）。 */
internal fun EchoPlugin.registerWebUi(stats: EchoWebStats, hooks: EchoHookStore = EchoHookStore()) {
    webUi {
        // ---- 数据源（GET /api/plugins/echo/ui/data/{name}）----
        dataSource("summary") {
            mapOf(
                "pingCount" to readPingCountKv(),
                "greeting" to config.greeting,
                "sayPrefix" to config.sayPrefix,
                "heartbeatSeconds" to config.heartbeatIntervalSeconds,
                "recentCount" to stats.recent().size,
                "heartbeatState" to if (config.heartbeatIntervalSeconds > 0) "心跳开启" else "心跳关闭",
            )
        }
        dataSource("history") { call -> stats.history((call.queryInt("hours") ?: 12).coerceIn(1, 24)) }
        dataSource("recentPage") { call ->
            stats.recentPage(
                keyword = call.query("q").orEmpty(),
                scope = call.query("scope").orEmpty(),
                page = (call.queryInt("page") ?: 1).coerceAtLeast(1),
                pageSize = (call.queryInt("pageSize") ?: 10).coerceIn(1, 50),
                sort = call.query("sort") ?: "at",
                sortDir = call.query("sortDir") ?: "desc",
            )
        }
        dataSource("recentDetail") { call ->
            val id = call.queryLong("id") ?: throw WebBadRequestException("缺少有效的回显记录 id")
            stats.findRecent(id) ?: mapOf("error" to "记录不存在或已过期")
        }
        dataSource("tagOptions") { call ->
            when (call.query("scope")) {
                "group" -> listOf("问答", "通知", "其他")
                "private" -> listOf("咨询", "提醒", "其他")
                "console" -> listOf("系统", "测试")
                else -> emptyList()
            }.map { mapOf("value" to it, "label" to it) }
        }

        // ---- 动作（POST /api/plugins/echo/ui/actions/{name}，默认 admin + 审计）----
        action("setGreeting") { call ->
            val greeting = (call.body<Map<String, Any?>>()["greeting"] as? String)?.trim().orEmpty()
            if (greeting.length !in 2..80) return@action ActionResult.fail("问候语长度必须为 2–80 个字符")
            config = config.copy(greeting = greeting)
            configStore.save("config.conf", config)
            publish("updated")
            ActionResult.ok("问候语已更新", refresh = listOf("summary"))
        }
        action("resetPingCount") {
            context.storage.kv().put(KV_PING_COUNT, "0".toByteArray())
            publish("updated")
            ActionResult.ok("/ping 计数已清零", refresh = listOf("summary"))
        }
        action("clearRecent") {
            stats.clearRecent()
            publish("recent-updated")
            ActionResult.ok("已清空", refresh = listOf("recentPage", "summary"))
        }
        action("updateRecentTag") { call ->
            val request = call.body<Map<String, Any?>>()
            val id = (request["id"] as? Number)?.toLong() ?: request["id"]?.toString()?.toLongOrNull()
                ?: return@action ActionResult.fail("回显记录 id 无效")
            val scope = request["scope"] as? String ?: return@action ActionResult.fail("请选择消息来源")
            val tag = request["tag"] as? String ?: return@action ActionResult.fail("请选择标签")
            val allowedTags = when (scope) {
                "group" -> setOf("问答", "通知", "其他")
                "private" -> setOf("咨询", "提醒", "其他")
                "console" -> setOf("系统", "测试")
                else -> emptySet()
            }
            if (tag !in allowedTags) return@action ActionResult.fail("该消息来源不支持所选标签")
            if (!stats.updateRecentTag(id, scope, tag)) return@action ActionResult.fail("记录不存在或已过期")
            publish("recent-updated")
            ActionResult.ok("回显记录标签已更新", refresh = listOf("recentPage", "recentDetail", "summary"))
        }
        action("deleteRecent") { call ->
            val selected = call.body<Map<String, Any?>>() ["selection"] as? List<*> ?: emptyList<Any?>()
            val ids = selected.mapNotNull { value ->
                (value as? Number)?.toLong() ?: value?.toString()?.toLongOrNull()
            }.toSet()
            if (ids.isEmpty()) return@action ActionResult.fail("请先选择回显记录")
            val deleted = stats.removeRecent(ids)
            publish("recent-updated")
            ActionResult.ok("已批量清理 $deleted 条回显记录", refresh = listOf("recentPage", "summary"))
        }

        // ---- 可编辑列表示例：推送目标（列表 + 新增 + 编辑回填 + 删除）----
        dataSource("hooks") { hooks.list().map(hooks::view) }
        dataSource("hookDetail") { call ->
            val id = call.queryLong("id") ?: throw WebBadRequestException("缺少有效的推送目标 id")
            hooks.find(id)?.let(hooks::view) ?: mapOf("error" to "推送目标不存在")
        }
        action("createHook") { call ->
            val input = HookInput.parse(call.body())
            input.error(requireToken = false)?.let { return@action ActionResult.fail(it) }
            val hook = hooks.create(input.name, input.url, input.token, input.enabled, input.note)
            publish("hooks-updated")
            ActionResult.ok("已新增推送目标「${hook.name}」", refresh = listOf("hooks"))
        }
        action("updateHook") { call ->
            val request = call.body<Map<String, Any?>>()
            val id = request["id"].asIdOrNull() ?: return@action ActionResult.fail("推送目标 id 无效")
            val input = HookInput.parse(request)
            input.error(requireToken = false)?.let { return@action ActionResult.fail(it) }
            hooks.update(id, input.name, input.url, input.token, input.enabled, input.note)
                ?: return@action ActionResult.fail("推送目标不存在")
            publish("hooks-updated")
            ActionResult.ok("推送目标已保存", refresh = listOf("hooks", "hookDetail"))
        }
        action("deleteHook") { call ->
            val id = call.body<Map<String, Any?>>()["id"].asIdOrNull()
                ?: return@action ActionResult.fail("推送目标 id 无效")
            val removed = hooks.delete(id) ?: return@action ActionResult.fail("推送目标不存在")
            publish("hooks-updated")
            ActionResult.ok("已删除推送目标「${removed.name}」", refresh = listOf("hooks"))
        }

        // ---- 页面 /p/echo/dashboard ----
        page("dashboard", title = "Echo 看板", icon = "zap", keywords = listOf("echo", "ping", "回显")) {
            source("summary", topics = listOf("updated", "recent-updated"))
            source("history", query = mapOf("hours" to "12"), refreshSec = 60, topics = listOf("updated"))
            source(
                "recentPage",
                query = mapOf(
                    "q" to "{query.q}",
                    "scope" to "{query.scope}",
                    "page" to "{query.page}",
                    "pageSize" to "{query.pageSize}",
                    "sort" to "{query.sort}",
                    "sortDir" to "{query.sortDir}",
                ),
                refreshSec = 15,
                topics = listOf("recent-updated"),
            )

            grid(columns = 4) {
                stat("/ping 累计", bind = "summary.pingCount", unit = "次", format = ValueFormat.NUMBER, icon = "zap")
                stat("最近回显", bind = "summary.recentCount", unit = "条", hint = "最多保留 50 条")
                stat("心跳间隔", bind = "summary.heartbeatSeconds", unit = "秒", hintBind = "summary.heartbeatState")
                stat("回显前缀", bind = "summary.sayPrefix", tone = Tone.ACCENT)
            }
            grid(columns = "2:1") {
                card("近 12 小时 /ping", subtitle = "每小时次数") {
                    barChart(bind = "history", x = "label", y = "value", height = 160)
                }
                card("当前问候语") {
                    headerAction(
                        "resetPingCount", "清零计数", tone = ActionTone.DANGER,
                        confirm = "确定把 /ping 累计次数清零？", refresh = listOf("summary"),
                    )
                    text(bind = "summary.greeting")
                    form("setGreeting", submitLabel = "保存问候语", refresh = listOf("summary")) {
                        textarea(
                            "greeting", "新的问候语", required = true,
                            placeholder = "你好，我是 XkBot", minLength = 2, maxLength = 80,
                        )
                    }
                }
            }
            card("最近 /echo say", subtitle = "URL 筛选、服务端分页与排序；最多保留 50 条") {
                headerAction("clearRecent", "清空全部", tone = ActionTone.DANGER, confirm = "清空全部最近回显记录？")
                filters {
                    search("q", "搜索", placeholder = "发送者、内容或标签")
                    select(
                        "scope", "消息来源",
                        listOf(FieldOption("all", "全部"), FieldOption("group", "群聊"), FieldOption("private", "私聊"), FieldOption("console", "控制台")),
                        default = "all",
                    )
                }
                table(
                    bind = "recentPage.items",
                    rowKey = "id",
                    empty = "还没有人用过 /echo say",
                    server = ServerTable(
                        totalBind = "recentPage.total",
                        pageParam = "page",
                        pageSizeParam = "pageSize",
                        defaultPageSize = 10,
                        pageSizeOptions = listOf(5, 10, 20),
                        sortParam = "sort",
                        sortDirParam = "sortDir",
                    ),
                    selectable = true,
                    selectionKey = "id",
                ) {
                    column("at", "时间", format = ValueFormat.RELATIVE)
                    column("sender", "发送者")
                    column("scope", "来源")
                    column("tag", "标签")
                    column("text", "内容")
                    column("length", "字数", format = ValueFormat.NUMBER, align = Align.RIGHT)
                    openOverlay("recent-detail", "详情", params = mapOf("id" to "{row.id}"), tone = ActionTone.PRIMARY)
                    bulkAction(
                        "deleteRecent", "清理所选", tone = ActionTone.DANGER,
                        confirm = "删除选中的回显记录？", refresh = listOf("recentPage", "summary"),
                    )
                }
            }
            drawer("recent-detail", title = "回显记录详情", subtitle = "从当前表格行参数加载") {
                source("recentDetail", query = mapOf("id" to "{param.id}"))
                kv {
                    item("发送者", "recentDetail.sender")
                    item("消息来源", "recentDetail.scope")
                    item("标签", "recentDetail.tag")
                    item("时间", "recentDetail.at", format = ValueFormat.DATETIME)
                }
                text(bind = "recentDetail.text")
                actions {
                    openOverlay(
                        "recent-edit", "编辑标签", params = mapOf("id" to "{param.id}"),
                        tone = ActionTone.PRIMARY,
                    )
                }
            }
            dialog("recent-edit", title = "编辑回显标签", subtitle = "来源改变时，标签选项会重新加载") {
                source("recentDetail", query = mapOf("id" to "{param.id}"))
                text(bind = "recentDetail.text")
                form(
                    "updateRecentTag",
                    submitLabel = "保存标签",
                    body = mapOf("id" to "{param.id}"),
                    refresh = listOf("recentPage", "recentDetail", "summary"),
                ) {
                    select(
                        "scope", "消息来源",
                        listOf(FieldOption("group", "群聊"), FieldOption("private", "私聊"), FieldOption("console", "控制台")),
                        required = true,
                        help = "选择目标消息来源，标签列表会随之变化",
                    )
                    selectFrom(
                        "tag", "标签", source = "tagOptions",
                        query = mapOf("scope" to "{form.scope}"),
                        required = true,
                        help = "选项由 tagOptions 数据源按消息来源提供",
                    )
                }
            }
            tabs {
                tab("配置") { configForm() }
                tab("日志") { logView(levels = listOf("INFO", "WARN", "ERROR"), limit = 200) }
                tab("说明") {
                    markdown(
                        "这个页面由 **echo 示例插件** 用 Kotlin DSL 注册，源码见 `samples/echo-plugin`。\n\n" +
                            "- 指标与图表来自数据源 `summary` / `history`\n- 表单提交调用动作 `setGreeting`",
                    )
                }
            }
        }

        // ---- 页面 /p/echo/hooks：可编辑列表（新增 / 编辑回填 / 删除）----
        page("hooks", title = "推送目标", keywords = listOf("echo", "hook", "推送", "编辑示例")) {
            source("hooks", topics = listOf("hooks-updated"))

            card("推送目标", subtitle = "示例数据只存内存；令牌是敏感字段，列表与详情都不回显") {
                headerOpenOverlay("hook-create", "新增推送目标", tone = ActionTone.PRIMARY)
                table(bind = "hooks", rowKey = "id", empty = "还没有推送目标，点右上角新增") {
                    column("name", "名称")
                    ellipsisColumn("url", "地址")
                    badgeColumn("state", "状态", tones = mapOf("启用" to Tone.OK, "停用" to Tone.DEFAULT))
                    column("tokenSet", "令牌")
                    mutedColumn("updatedAt", "更新于", format = ValueFormat.RELATIVE)
                    openOverlay("hook-edit", "编辑", params = mapOf("id" to "{row.id}"), tone = ActionTone.PRIMARY)
                    rowAction(
                        "deleteHook", "删除", tone = ActionTone.DANGER,
                        confirm = "确定删除这个推送目标？", body = mapOf("id" to "{row.id}"), refresh = listOf("hooks"),
                    )
                }
            }
            // 新增：空表单，不声明 initial。
            dialog("hook-create", title = "新增推送目标") {
                form("createHook", submitLabel = "新增", refresh = listOf("hooks")) { hookFields(creating = true) }
            }
            // 编辑：弹窗按 {param.id} 加载 hookDetail，表单用 initial 回填同名字段；password 字段不回填。
            dialog("hook-edit", title = "编辑推送目标", subtitle = "字段已按当前记录回填；令牌留空则保持原值") {
                source("hookDetail", query = mapOf("id" to "{param.id}"))
                form(
                    "updateHook",
                    submitLabel = "保存",
                    body = mapOf("id" to "{param.id}"),
                    refresh = listOf("hooks", "hookDetail"),
                    initial = "hookDetail",
                ) { hookFields(creating = false) }
            }
        }

        // ---- 总览小组件 ----
        widget("pings", title = "/ping 次数", size = WidgetSize.SM, link = "/p/echo/dashboard") {
            source("summary", topics = listOf("updated"))
            stat("/ping 累计", bind = "summary.pingCount", unit = "次")
        }
    }
}

/** 新增与编辑共用的字段；key 与 hookDetail 返回的字段同名，编辑弹窗靠它回填。 */
private fun FormBuilder.hookFields(creating: Boolean) {
    text("name", "名称", required = true, placeholder = "运维群通知", minLength = 2, maxLength = 30)
    text("url", "地址", required = true, placeholder = "https://example.com/hooks/…", maxLength = 200)
    password(
        "token", "访问令牌", maxLength = 128,
        help = if (creating) "可选；保存后不会在页面上回显" else "留空则保持原值；不会回填到表单",
    )
    switch("enabled", "启用", default = true)
    textarea("note", "备注", maxLength = 200)
}
