package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import top.zoyn.xkbot.web.account.Account
import top.zoyn.xkbot.web.account.AccountStore
import top.zoyn.xkbot.web.account.LoginResult
import top.zoyn.xkbot.web.auth.IpAllowList
import top.zoyn.xkbot.web.auth.LoginRateLimiter
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.auth.currentAccount
import top.zoyn.xkbot.web.auth.currentSessionToken
import top.zoyn.xkbot.web.auth.stripPort
import top.zoyn.xkbot.web.service.AuditLogService

@Serializable
public data class LoginRequest(val username: String, val password: String)

@Serializable
public data class LoginResponse(val ok: Boolean, val message: String = "", val token: String = "")

/**
 * 当前账号信息；不暴露 password_hash。
 */
@Serializable
public data class MeDto(
    val id: Long,
    val username: String,
    val role: String,
    val createdAt: Long,
    val lastLoginAt: Long?,
)

@Serializable
public data class ChangePasswordRequest(val oldPassword: String, val newPassword: String)

@Serializable
public data class AuthActionResult(val ok: Boolean, val message: String = "")

/**
 * 注册 `/api/auth/...` 路由。
 *
 * - POST `/api/auth/login`     用户名 + 密码 → session token；失败 ok=false（HTTP 仍 200，
 *   速率限制超限时由 [rateLimiter] 兜底走 429）
 * - POST `/api/auth/logout`    销毁当前 session（要求已登录）
 * - GET  `/api/auth/me`        返回当前账号信息（要求已登录）
 * - POST `/api/auth/password`  修改自己的密码（要求已登录），保留当前 session 让本设备
 *   不掉线，删掉同账号其它 session
 *
 * 鉴权失败统一 401；登录请求自身不走 [TokenAuth.verify]（无 token 路径）。
 */
public fun Route.authRoutes(
    auth: TokenAuth,
    accountStore: AccountStore,
    auditLogService: AuditLogService,
    rateLimiter: LoginRateLimiter,
    ipAllowList: IpAllowList = IpAllowList.of(emptyList()),
) {
    post("/api/auth/login") {
        val remoteAddr = stripPort(call.request.local.remoteAddress)
        // IP 白名单：登录接口同样受白名单约束，把爆破挡在最外层
        if (!ipAllowList.allowAll && !ipAllowList.isAllowed(remoteAddr)) {
            call.respond(HttpStatusCode.Forbidden, LoginResponse(false, "Forbidden"))
            return@post
        }
        // 登录路径独立速率限制：与一般 token 鉴权失败共用 rateLimiter，避免被刷
        if (rateLimiter.isLimited(remoteAddr)) {
            call.respond(
                HttpStatusCode.TooManyRequests,
                LoginResponse(ok = false, message = "短时间内登录失败次数过多，请稍后重试"),
            )
            return@post
        }
        val req = try {
            call.receive<LoginRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, LoginResponse(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        if (req.username.isBlank() || req.password.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, LoginResponse(false, "用户名 / 密码不能为空"))
            return@post
        }
        val result = accountStore.login(
            username = req.username,
            password = req.password,
            userAgent = call.request.headers["User-Agent"],
            remoteAddr = remoteAddr,
        )
        when (result) {
            is LoginResult.Success -> {
                auditLogService.record(
                    source = "web",
                    type = "account.login",
                    target = "user=${result.account.username} from=$remoteAddr",
                    ok = true,
                    message = "",
                )
                call.respond(LoginResponse(ok = true, token = result.sessionToken))
            }
            LoginResult.Failure -> {
                rateLimiter.recordFailure(remoteAddr)
                auditLogService.record(
                    source = "web",
                    type = "account.login.fail",
                    target = "user=${req.username} from=$remoteAddr",
                    ok = false,
                    message = "用户名或密码错误",
                )
                call.respond(LoginResponse(ok = false, message = "用户名或密码错误"))
            }
        }
    }

    post("/api/auth/logout") {
        if (!auth.verify(call)) return@post
        val account = call.currentAccount() ?: return@post
        val token = call.currentSessionToken()
        if (token != null) accountStore.deleteSession(token)
        auditLogService.record(
            source = "web",
            type = "account.logout",
            target = "user=${account.username}",
            ok = true,
            message = "",
        )
        call.respond(AuthActionResult(true, "已登出"))
    }

    get("/api/auth/me") {
        if (!auth.verify(call)) return@get
        val account = call.currentAccount() ?: return@get
        call.respond(account.toMeDto())
    }

    post("/api/auth/password") {
        if (!auth.verify(call)) return@post
        val account = call.currentAccount() ?: return@post
        val sessionToken = call.currentSessionToken()
        val req = try {
            call.receive<ChangePasswordRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, AuthActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        // 校验旧密码：用 verifyPassword 而非 login，避免创建临时 session + 重复审计
        if (!accountStore.verifyPassword(account.id, req.oldPassword)) {
            auditLogService.record(
                source = "web",
                type = "account.password.fail",
                target = "user=${account.username}",
                ok = false,
                message = "旧密码错误",
            )
            call.respond(AuthActionResult(false, "旧密码错误"))
            return@post
        }

        try {
            val ok = accountStore.updatePassword(
                id = account.id,
                newPassword = req.newPassword,
                keepSessionToken = sessionToken,
            )
            if (!ok) {
                call.respond(AuthActionResult(false, "账号不存在"))
                return@post
            }
            auditLogService.record(
                source = "web",
                type = "account.password.self",
                target = "user=${account.username}",
                ok = true,
                message = "已修改密码并吊销其它设备 session",
            )
            call.respond(AuthActionResult(true, "密码已修改"))
        } catch (e: IllegalArgumentException) {
            call.respond(AuthActionResult(false, e.message ?: "密码不合法"))
        }
    }
}

internal fun Account.toMeDto(): MeDto = MeDto(
    id = id,
    username = username,
    role = role,
    createdAt = createdAt,
    lastLoginAt = lastLoginAt,
)
