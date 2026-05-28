package top.zoyn.xkbot.web.route

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.AuditLogService

/**
 * 注册 `GET /api/audit`：审计日志查询。
 *
 * Query 参数：
 * - `limit`：返回条数上限（默认 200，0/负数取 capacity）
 * - `type`：按操作类型前缀过滤（如 `plugin.` 匹配所有插件相关）
 * - `q`：在 target / message 上做大小写不敏感包含匹配
 *
 * 返回**最近的 N 条**（按时间倒序）。
 */
public fun Route.auditRoutes(auth: TokenAuth, service: AuditLogService) {
    get("/api/audit") {
        if (!auth.verify(call)) return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: 200
        val type = call.request.queryParameters["type"].orEmpty()
        val q = call.request.queryParameters["q"].orEmpty()
        call.respond(service.snapshot(limit = limit, typePrefix = type, query = q))
    }
}
