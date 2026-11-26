package top.zoyn.xkbot.samples.echo

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 「推送目标」示例数据：演示 Tier 1 的可编辑列表（新增 / 编辑回填 / 删除）。
 *
 * 只存内存，插件重载后恢复为示例数据；真实插件应写入 KV 或配置文件。
 * [token] 是敏感字段：列表与详情数据源都不返回它，只返回 `tokenSet` 表示是否已配置。
 */
internal class EchoHookStore {
    data class Hook(
        val id: Long,
        val name: String,
        val url: String,
        val token: String,
        val enabled: Boolean,
        val note: String,
        val updatedAt: Long,
    )

    private val ids = AtomicLong(0)
    private val hooks = ConcurrentHashMap<Long, Hook>()

    init {
        create("运维群通知", "https://example.com/hooks/ops", "demo-token-1", enabled = true, note = "每次 /echo say 推送一份")
        create("日报机器人", "https://example.com/hooks/daily", "", enabled = false, note = "")
    }

    fun list(): List<Hook> = hooks.values.sortedBy { it.id }

    fun find(id: Long): Hook? = hooks[id]

    fun create(name: String, url: String, token: String, enabled: Boolean, note: String): Hook {
        val hook = Hook(ids.incrementAndGet(), name, url, token, enabled, note, System.currentTimeMillis())
        hooks[hook.id] = hook
        return hook
    }

    /** [token] 为空表示不修改原值；记录不存在时返回 null。 */
    fun update(id: Long, name: String, url: String, token: String, enabled: Boolean, note: String): Hook? =
        hooks.computeIfPresent(id) { _, old ->
            old.copy(
                name = name, url = url, token = token.ifEmpty { old.token },
                enabled = enabled, note = note, updatedAt = System.currentTimeMillis(),
            )
        }

    fun delete(id: Long): Hook? = hooks.remove(id)

    /** 给前端的视图：不含 token。 */
    fun view(hook: Hook): Map<String, Any?> = mapOf(
        "id" to hook.id,
        "name" to hook.name,
        "url" to hook.url,
        "tokenSet" to if (hook.token.isNotEmpty()) "已配置" else "未配置",
        "enabled" to hook.enabled,
        "state" to if (hook.enabled) "启用" else "停用",
        "note" to hook.note,
        "updatedAt" to hook.updatedAt,
    )
}

/** 新增 / 编辑表单提交的字段；校验规则两者共用。 */
internal data class HookInput(
    val name: String,
    val url: String,
    val token: String,
    val enabled: Boolean,
    val note: String,
) {
    /** 返回第一条校验失败信息；全部通过时返回 null。 */
    fun error(requireToken: Boolean): String? = when {
        name.length !in 2..30 -> "名称长度必须为 2–30 个字符"
        !url.startsWith("https://") && !url.startsWith("http://") -> "地址必须以 http:// 或 https:// 开头"
        url.length > 200 -> "地址不能超过 200 个字符"
        requireToken && token.isEmpty() -> "请填写访问令牌"
        token.length > 128 -> "访问令牌不能超过 128 个字符"
        note.length > 200 -> "备注不能超过 200 个字符"
        else -> null
    }

    companion object {
        fun parse(body: Map<String, Any?>): HookInput = HookInput(
            name = (body["name"] as? String)?.trim().orEmpty(),
            url = (body["url"] as? String)?.trim().orEmpty(),
            token = (body["token"] as? String)?.trim().orEmpty(),
            enabled = body["enabled"] == true || body["enabled"]?.toString() == "true",
            note = (body["note"] as? String)?.trim().orEmpty(),
        )
    }
}

/** 表单 / 行操作传来的 id 可能是数字或字符串。 */
internal fun Any?.asIdOrNull(): Long? = (this as? Number)?.toLong() ?: this?.toString()?.trim()?.toLongOrNull()