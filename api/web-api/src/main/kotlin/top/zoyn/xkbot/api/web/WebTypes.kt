package top.zoyn.xkbot.api.web

/**
 * Web 账号角色（DESIGN §3.11）。与 LuckPerms 节点无关，只对应 Web 控制台账号的 `role`。
 *
 * 线上表示一律小写：`user` / `admin` / `superadmin`（API-CONTRACT §7.1）。
 */
public enum class WebRole(public val wire: String, public val rank: Int) {
    USER("user", 1),
    ADMIN("admin", 2),
    SUPERADMIN("superadmin", 3),
    ;

    /** 当前角色是否满足 [required]（等级 ≥）。 */
    public fun satisfies(required: WebRole): Boolean = rank >= required.rank

    public companion object {
        /** 按小写名解析；未知值返回 null。 */
        public fun fromWire(value: String?): WebRole? = entries.firstOrNull { it.wire == value?.trim()?.lowercase() }
    }
}

/** Tier 2 页面的隔离方式（DESIGN §3.9）。全局 `web-console.plugin-isolation = "iframe"` 时一律按 IFRAME。 */
public enum class Isolation(public val wire: String) {
    SHADOW("shadow"),
    IFRAME("iframe"),
}

/** 当前登录的 Web 账号。 */
public data class WebAccount(
    public val username: String,
    public val role: WebRole,
)

/**
 * 动作处理器的返回值，序列化为 `{"ok": true, "message": "", "data": null, "refresh": ["ranking"]}`。
 *
 * - [ok] 为 false 时 HTTP 仍是 200，前端按 `ok` 显示失败通知
 * - [data] 按数据源返回值的规则序列化（API-CONTRACT §7.2）
 * - [refresh] 成功后需要重新拉取的数据源名
 */
public data class ActionResult(
    public val ok: Boolean = true,
    public val message: String = "",
    public val data: Any? = null,
    public val refresh: List<String> = emptyList(),
) {
    public companion object {
        public fun ok(message: String = "", data: Any? = null, refresh: List<String> = emptyList()): ActionResult =
            ActionResult(ok = true, message = message, data = data, refresh = refresh)

        public fun fail(message: String, data: Any? = null): ActionResult =
            ActionResult(ok = false, message = message, data = data)
    }
}

/**
 * 处理器里抛出它表示请求本身不合法（参数缺失、body 解析失败等），宿主返回 400，
 * 不当成插件故障（500）。
 */
public class WebBadRequestException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/** 名称规则（DESIGN §3.4）。宿主注册表与 DSL 共用。 */
public object WebNames {
    /** 页面 / 小组件 id：`[a-z0-9-]{1,32}`；`_` 开头保留给宿主（如 `_about`）。 */
    public val PAGE_ID: Regex = Regex("[a-z0-9-]{1,32}")

    /** 数据源 / 动作名：字母、数字、`_`、`-`、`.`，1–64 位，不能含 `..`（与前端 SDK assertName 一致）。 */
    public val HANDLER_NAME: Regex = Regex("[A-Za-z0-9_.-]{1,64}")

    /** `publish` 的 topic 段：字母、数字、`_`、`-`；多段用 `.` 连接。 */
    public val TOPIC_SEGMENT: Regex = Regex("[A-Za-z0-9_-]{1,64}")

    public fun isValidPageId(id: String): Boolean = PAGE_ID.matches(id)

    public fun isValidHandlerName(name: String): Boolean = HANDLER_NAME.matches(name) && !name.contains("..")

    public fun isValidTopic(topic: String): Boolean =
        topic.isNotEmpty() && topic.split('.').all { TOPIC_SEGMENT.matches(it) }
}
