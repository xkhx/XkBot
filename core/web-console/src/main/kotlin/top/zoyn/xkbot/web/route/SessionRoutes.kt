package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import kotlinx.serialization.Serializable
import top.zoyn.xkbot.web.account.AccountStore
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.auth.currentAccount
import top.zoyn.xkbot.web.auth.currentSessionToken
import top.zoyn.xkbot.web.service.AuditLogService

/** 单条 session 的对外 DTO（不含 token）。 */
@Serializable
public data class SessionDto(
    val id: Long,
    val createdAt: Long,
    val lastUsedAt: Long,
    val userAgent: String? = null,
    val remoteAddr: String? = null,
    /** 是否当前请求所在的 session（前端禁用"吊销"按钮）。 */
    val isCurrent: Boolean,
)

@Serializable
public data class RevokeSessionResult(val ok: Boolean, val message: String = "")

/**
 * 注册 `/api/auth/sessions` 系列路由：自助列出 / 吊销自己的活跃 session。
 *
 * - GET    `/api/auth/sessions`        列出当前账号的活跃 session（按 last_used_at 倒序）
 * - DELETE `/api/auth/sessions/{id}`   吊销指定 id 的 session（双条件校验，仅能删自己的）
 *
 * 鉴权：任意已登录用户（[TokenAuth.verify]）。仅能操作自己 account 下的 session，
 * 后端按 `(id AND account_id)` 双条件 DELETE 防越权。
 */
public fun Route.sessionRoutes(
    auth: TokenAuth,
    accountStore: AccountStore,
    auditLogService: AuditLogService,
) {
    get("/api/auth/sessions") {
        if (!auth.verify(call)) return@get
        val account = call.currentAccount() ?: return@get
        val currentToken = call.currentSessionToken()
        val currentSessionId = currentToken?.let(accountStore::lookupSessionId)
        val list = accountStore.listActiveSessions(account.id).map { s ->
            SessionDto(
                id = s.id,
                createdAt = s.createdAt,
                lastUsedAt = s.lastUsedAt,
                userAgent = s.userAgent,
                remoteAddr = s.remoteAddr,
                isCurrent = s.id == currentSessionId,
            )
        }
        call.respond(list)
    }

    delete("/api/auth/sessions/{id}") {
        if (!auth.verify(call)) return@delete
        val account = call.currentAccount() ?: return@delete
        val id = call.parameters["id"]?.toLongOrNull()
        if (id == null) {
            call.respond(HttpStatusCode.BadRequest, RevokeSessionResult(false, "id 必须是数字"))
            return@delete
        }
        // 防把自己当前会话吊销了（一吊销立刻被踢回登录页，体验糟）。前端已禁用按钮，
        // 后端再加一道兜底。
        val currentToken = call.currentSessionToken()
        val currentSessionId = currentToken?.let(accountStore::lookupSessionId)
        if (id == currentSessionId) {
            call.respond(
                HttpStatusCode.BadRequest,
                RevokeSessionResult(false, "不能吊销当前设备 session；请使用登出"),
            )
            return@delete
        }
        val ok = accountStore.revokeSessionById(id, account.id)
        auditLogService.record(
            source = "web",
            type = "account.session.revoke",
            target = "user=${account.username} session_id=$id",
            ok = ok,
            message = if (ok) "已吊销 session" else "session 不存在或越权",
        )
        call.respond(RevokeSessionResult(ok, if (ok) "已吊销" else "session 不存在"))
    }
}
