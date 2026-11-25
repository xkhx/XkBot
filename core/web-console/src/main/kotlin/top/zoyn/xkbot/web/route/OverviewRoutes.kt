package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.auth.currentAccount
import top.zoyn.xkbot.web.overview.OkResponse
import top.zoyn.xkbot.web.overview.OverviewService
import top.zoyn.xkbot.web.service.AuditLogService
import top.zoyn.xkbot.web.service.BatchRequestBody
import top.zoyn.xkbot.web.service.BatchRequestResult
import top.zoyn.xkbot.web.service.HandleRequestBody
import top.zoyn.xkbot.web.service.HandleRequestResult
import top.zoyn.xkbot.web.service.RequestService

/**
 * 总览（API-CONTRACT §4）：
 * - GET `/api/overview`（任意已登录账号）
 * - POST `/api/overview/security/ack`（admin）：记录「知道了」并写审计 `overview.ack`
 */
public fun Route.overviewRoutes(auth: TokenAuth, overview: OverviewService, audit: AuditLogService) {
    get("/api/overview") {
        if (!auth.verify(call)) return@get
        call.respond(overview.snapshot())
    }

    post("/api/overview/security/ack") {
        if (!auth.verifyAdmin(call)) return@post
        val at = overview.ackSecurity()
        audit.record(
            source = "web",
            type = "overview.ack",
            target = "security",
            ok = true,
            message = "已确认安全事件（ackAt=$at）",
            actor = call.currentAccount()?.username,
        )
        call.respond(OkResponse(true))
    }
}

/**
 * 申请（API-CONTRACT §5）：
 * - GET `/api/requests`（任意已登录账号）
 * - POST `/api/requests/batch`（admin）
 * - POST `/api/requests/{id}`（admin）
 *
 * [requests] 为 null（未接入申请存储）时 GET 返回空列表，POST 返回 `ok=false`。
 * 请求体缺少 `approve` 等必填字段 → 400（不做默认同意）。
 */
public fun Route.requestRoutes(auth: TokenAuth, requests: RequestService?) {
    get("/api/requests") {
        if (!auth.verify(call)) return@get
        call.respond(requests?.list().orEmpty())
    }

    post("/api/requests/batch") {
        if (!auth.verifyAdmin(call)) return@post
        val body = runCatching { call.receive<BatchRequestBody>() }.getOrNull()
        if (body == null) {
            call.respond(HttpStatusCode.BadRequest, BatchRequestResult(false, message = "请求体格式错误：需要 ids 与 approve"))
            return@post
        }
        if (requests == null) {
            call.respond(BatchRequestResult(false, failed = body.ids.size, message = "申请处理未启用"))
            return@post
        }
        call.respond(requests.batch(body, call.currentAccount()?.username))
    }

    post("/api/requests/{id}") {
        if (!auth.verifyAdmin(call)) return@post
        val id = call.parameters["id"]
        if (id.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, HandleRequestResult(false, "缺少申请 id"))
            return@post
        }
        val body = runCatching { call.receive<HandleRequestBody>() }.getOrNull()
        if (body == null) {
            call.respond(HttpStatusCode.BadRequest, HandleRequestResult(false, "请求体格式错误：需要 approve"))
            return@post
        }
        if (requests == null) {
            call.respond(HandleRequestResult(false, "申请处理未启用"))
            return@post
        }
        call.respond(requests.handle(id, body, call.currentAccount()?.username))
    }
}
