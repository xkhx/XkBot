package top.zoyn.xkbot.web.route

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.AuditLogService
import top.zoyn.xkbot.web.service.AuditPersistence

/**
 * 注册 `GET /api/audit`：审计日志查询。
 *
 * Query 参数：
 * - `source`：`memory`（默认，内存环形缓冲）/ `persistent`（数据库持久化的关键安全事件）
 * - `limit`：返回条数上限（memory 默认 200，persistent 默认 200，封顶 [AuditPersistence.MAX_LIMIT]）
 * - `offset`：仅 `persistent` 模式生效，跳过的条数（默认 0）
 * - `type`：按操作类型前缀过滤（如 `plugin.` 匹配所有插件相关）
 * - `q`：在 target / message 上做大小写不敏感包含匹配
 *
 * 默认按时间倒序返回最近的 N 条。
 */
public fun Route.auditRoutes(
    auth: TokenAuth,
    service: AuditLogService,
    persistence: AuditPersistence? = null,
) {
    get("/api/audit") {
        if (!auth.verify(call)) return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 200
        val offset = call.request.queryParameters["offset"]?.toIntOrNull() ?: 0
        val type = call.request.queryParameters["type"].orEmpty()
        val q = call.request.queryParameters["q"].orEmpty()
        val source = call.request.queryParameters["source"].orEmpty()
        if (source == "persistent") {
            if (persistence == null) {
                // 未启用持久化时仍返回空数组而非报错，前端 tab 切换体验稳定
                call.respond(emptyList<top.zoyn.xkbot.web.service.AuditEntry>())
                return@get
            }
            call.respond(persistence.query(limit = limit, offset = offset, typePrefix = type, query = q))
        } else {
            call.respond(service.snapshot(limit = limit, typePrefix = type, query = q))
        }
    }
}
