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
import top.zoyn.xkbot.web.account.FirstRunSetup
import top.zoyn.xkbot.web.account.LoginResult
import top.zoyn.xkbot.web.auth.LoginRateLimiter
import top.zoyn.xkbot.web.auth.SessionCookies
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.auth.currentAccount
import top.zoyn.xkbot.web.auth.currentSessionToken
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

/** `GET /api/auth/setup`：是否需要首次初始化。 */
@Serializable
public data class SetupStatusDto(val required: Boolean)

/** `POST /api/auth/setup`：安装码 + 第一个超级管理员的用户名和密码。 */
@Serializable
public data class SetupRequest(val code: String, val username: String, val password: String)

/**
 * 注册 `/api/auth/...` 路由。
 *
 * - POST `/api/auth/login`     用户名 + 密码 → session token；成功时同时下发 HttpOnly 会话 Cookie
 *   （HTTPS 下 `__Host-xk_session`，本机 HTTP 下 `xk_session`，见 [SessionCookies]），响应体仍返回 token；
 *   失败 ok=false（HTTP 仍 200，速率限制超限时由 [rateLimiter] 兜底走 429）
 * - POST `/api/auth/logout`    销毁当前 session 并下发过期 Cookie（要求已登录）
 * - GET  `/api/auth/me`        返回当前账号信息（要求已登录）
 * - POST `/api/auth/password`  修改自己的密码（要求已登录），保留当前 session 让本设备
 *   不掉线，删掉同账号其它 session
 * - GET  `/api/auth/setup`     公开：是否需要首次初始化（账号表为空且有待用安装码）
 * - POST `/api/auth/setup`     公开：安装码 + 用户名 + 密码 → 创建第一个超级管理员并直接登录，
 *   响应与登录相同；已初始化返回 409。安装码错误计入登录限流
 *
 * 鉴权失败统一 401；登录请求自身不走 [TokenAuth.verify]（无 token 路径）。
 * 客户端 IP（白名单 / 限流 / 审计 / session 记录）与 HTTPS 判断统一取 [TokenAuth.clientAddress]。
 *
 * @param sessionMaxAgeSeconds 会话 Cookie 的 Max-Age，应与 AccountStore 的 session 有效期一致
 * @param setup 首次初始化；null 时 setup 接口一律按「已初始化」处理
 */
public fun Route.authRoutes(
    auth: TokenAuth,
    accountStore: AccountStore,
    auditLogService: AuditLogService,
    rateLimiter: LoginRateLimiter,
    ipAllowChecker: (String) -> Boolean = { true },
    sessionMaxAgeSeconds: Long = AccountStore.DEFAULT_SESSION_IDLE_MILLIS / 1000,
    setup: FirstRunSetup? = null,
) {
    post("/api/auth/login") {
        val client = auth.clientAddress(call)
        val remoteAddr = client.ip
        // IP 白名单：登录接口同样受白名单约束，把爆破挡在最外层
        if (!ipAllowChecker(remoteAddr)) {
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
                    actor = result.account.username,
                )
                SessionCookies.issue(call, result.sessionToken, https = client.https, maxAgeSeconds = sessionMaxAgeSeconds)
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
        SessionCookies.clear(call, https = auth.clientAddress(call).https)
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

    get("/api/auth/setup") {
        val ip = auth.clientAddress(call).ip
        if (!ipAllowChecker(ip)) {
            call.respond(HttpStatusCode.Forbidden, AuthActionResult(false, "Forbidden"))
            return@get
        }
        call.respond(SetupStatusDto(required = setup?.required == true))
    }

    post("/api/auth/setup") {
        val client = auth.clientAddress(call)
        val remoteAddr = client.ip
        if (!ipAllowChecker(remoteAddr)) {
            call.respond(HttpStatusCode.Forbidden, LoginResponse(false, "Forbidden"))
            return@post
        }
        // 与登录共用限流：安装码错误计为一次失败，防止爆破
        if (rateLimiter.isLimited(remoteAddr)) {
            call.respond(
                HttpStatusCode.TooManyRequests,
                LoginResponse(ok = false, message = "短时间内失败次数过多，请稍后重试"),
            )
            return@post
        }
        val req = try {
            call.receive<SetupRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, LoginResponse(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        val result = setup?.complete(req.code, req.username, req.password) ?: FirstRunSetup.Result.NotRequired
        when (result) {
            FirstRunSetup.Result.NotRequired ->
                call.respond(HttpStatusCode.Conflict, LoginResponse(false, "控制台已初始化，请直接登录"))
            FirstRunSetup.Result.BadCode -> {
                rateLimiter.recordFailure(remoteAddr)
                auditLogService.record(
                    source = "web",
                    type = "account.setup.fail",
                    target = "user=${req.username} from=$remoteAddr",
                    ok = false,
                    message = "安装码错误",
                )
                call.respond(LoginResponse(false, "安装码错误，请核对 XkBot 启动日志里的安装码"))
            }
            is FirstRunSetup.Result.Invalid -> call.respond(LoginResponse(false, result.message))
            is FirstRunSetup.Result.Success -> {
                auditLogService.record(
                    source = "web",
                    type = "account.setup",
                    target = "user=${result.account.username} from=$remoteAddr",
                    ok = true,
                    message = "首次初始化：已创建超级管理员",
                    actor = result.account.username,
                )
                // 直接登录：沿用登录路径创建 session（记录 last_login_at / UA / IP）
                when (val login = accountStore.login(req.username, req.password, call.request.headers["User-Agent"], remoteAddr)) {
                    is LoginResult.Success -> {
                        SessionCookies.issue(call, login.sessionToken, https = client.https, maxAgeSeconds = sessionMaxAgeSeconds)
                        call.respond(LoginResponse(ok = true, token = login.sessionToken))
                    }
                    LoginResult.Failure -> call.respond(LoginResponse(false, "管理员已创建，请到登录页登录"))
                }
            }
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
