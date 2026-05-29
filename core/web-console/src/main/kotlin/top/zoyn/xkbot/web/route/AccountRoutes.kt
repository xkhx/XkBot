package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import top.zoyn.xkbot.web.account.AccountStore
import top.zoyn.xkbot.web.account.DuplicateUsernameException
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.auth.currentAccount
import top.zoyn.xkbot.web.service.AuditLogService

@Serializable
public data class AccountDto(
    val id: Long,
    val username: String,
    val role: String,
    val createdAt: Long,
    val lastLoginAt: Long?,
)

@Serializable
public data class CreateAccountRequest(
    val username: String,
    val password: String,
    val role: String = "user",
)

@Serializable
public data class UpdateRoleRequest(val role: String)

@Serializable
public data class ResetPasswordRequest(val newPassword: String)

@Serializable
public data class AccountActionResult(val ok: Boolean, val message: String = "")

/**
 * 注册 `/api/accounts/...` 路由。**全部要求 admin 权限**。
 *
 * - GET    `/api/accounts`                   列出所有账号
 * - POST   `/api/accounts`                   创建账号 { username, password, role }
 * - DELETE `/api/accounts/{id}`              删除账号；不能删自己 / 最后一个 admin
 * - POST   `/api/accounts/{id}/role`         升降角色 { role }；不能让最后一个 admin 降级
 * - POST   `/api/accounts/{id}/password`     重置他人密码 { newPassword }；同时清掉对方所有 session
 *
 * 业务结果统一 200；只在权限不足 / 路径参数错误 / 自封锁约束触发时返回 4xx。
 */
public fun Route.accountRoutes(
    auth: TokenAuth,
    accountStore: AccountStore,
    auditLogService: AuditLogService,
) {
    get("/api/accounts") {
        if (!auth.verifyAdmin(call)) return@get
        call.respond(accountStore.listAccounts().map { it.toDto() })
    }

    post("/api/accounts") {
        if (!auth.verifyAdmin(call)) return@post
        val operator = call.currentAccount() ?: return@post
        val req = try {
            call.receive<CreateAccountRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, AccountActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        val (ok, message, dto) = try {
            val acc = accountStore.createAccount(req.username, req.password, req.role)
            Triple(true, "账号已创建", acc.toDto())
        } catch (e: DuplicateUsernameException) {
            Triple(false, e.message ?: "用户名已存在", null)
        } catch (e: IllegalArgumentException) {
            Triple(false, e.message ?: "参数非法", null)
        }
        auditLogService.record(
            source = "web",
            type = "account.create",
            target = "operator=${operator.username} target=${req.username} role=${req.role}",
            ok = ok,
            message = message,
        )
        if (ok && dto != null) {
            call.respond(CreateAccountResponse(true, message, dto))
        } else {
            call.respond(CreateAccountResponse(false, message, null))
        }
    }

    delete("/api/accounts/{id}") {
        if (!auth.verifyAdmin(call)) return@delete
        val operator = call.currentAccount() ?: return@delete
        val id = call.parameters["id"]?.toLongOrNull()
        if (id == null) {
            call.respond(HttpStatusCode.BadRequest, AccountActionResult(false, "id 必须是数字"))
            return@delete
        }
        if (id == operator.id) {
            call.respond(AccountActionResult(false, "不能删除自己"))
            return@delete
        }
        val target = accountStore.getById(id)
        if (target == null) {
            call.respond(AccountActionResult(false, "账号不存在"))
            return@delete
        }
        // 防自锁：不能删掉最后一个 admin
        if (target.isAdmin && accountStore.countAdmins() <= 1) {
            call.respond(AccountActionResult(false, "不能删除最后一个管理员账号"))
            return@delete
        }
        val deleted = accountStore.deleteAccount(id)
        auditLogService.record(
            source = "web",
            type = "account.delete",
            target = "operator=${operator.username} target=${target.username}",
            ok = deleted,
            message = if (deleted) "账号已删除（含其全部 session）" else "删除失败",
        )
        call.respond(AccountActionResult(deleted, if (deleted) "账号已删除" else "删除失败"))
    }

    post("/api/accounts/{id}/role") {
        if (!auth.verifyAdmin(call)) return@post
        val operator = call.currentAccount() ?: return@post
        val id = call.parameters["id"]?.toLongOrNull()
        if (id == null) {
            call.respond(HttpStatusCode.BadRequest, AccountActionResult(false, "id 必须是数字"))
            return@post
        }
        val req = try {
            call.receive<UpdateRoleRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, AccountActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        val target = accountStore.getById(id)
        if (target == null) {
            call.respond(AccountActionResult(false, "账号不存在"))
            return@post
        }
        // 防自锁：最后一个 admin 想降级 → 拒绝
        if (target.isAdmin && req.role != AccountStore.ROLE_ADMIN && accountStore.countAdmins() <= 1) {
            call.respond(AccountActionResult(false, "不能降级最后一个管理员账号"))
            return@post
        }
        val ok = try {
            accountStore.updateRole(id, req.role)
        } catch (e: IllegalArgumentException) {
            call.respond(AccountActionResult(false, e.message ?: "角色非法"))
            return@post
        }
        auditLogService.record(
            source = "web",
            type = "account.role",
            target = "operator=${operator.username} target=${target.username} from=${target.role} to=${req.role}",
            ok = ok,
            message = if (ok) "角色已更新" else "更新失败",
        )
        call.respond(AccountActionResult(ok, if (ok) "角色已更新" else "更新失败"))
    }

    post("/api/accounts/{id}/password") {
        if (!auth.verifyAdmin(call)) return@post
        val operator = call.currentAccount() ?: return@post
        val id = call.parameters["id"]?.toLongOrNull()
        if (id == null) {
            call.respond(HttpStatusCode.BadRequest, AccountActionResult(false, "id 必须是数字"))
            return@post
        }
        val req = try {
            call.receive<ResetPasswordRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, AccountActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        val target = accountStore.getById(id)
        if (target == null) {
            call.respond(AccountActionResult(false, "账号不存在"))
            return@post
        }
        val ok = try {
            // 重置他人密码：清空对方所有 session（即使是 admin 重置自己也走这条；
            // 改自己密码应当走 /api/auth/password 那条带 keepSessionToken 的）
            accountStore.updatePassword(id, req.newPassword, keepSessionToken = null)
        } catch (e: IllegalArgumentException) {
            call.respond(AccountActionResult(false, e.message ?: "密码非法"))
            return@post
        }
        auditLogService.record(
            source = "web",
            type = "account.password",
            target = "operator=${operator.username} target=${target.username}",
            ok = ok,
            message = if (ok) "密码已重置（已吊销该账号所有 session）" else "重置失败",
        )
        call.respond(AccountActionResult(ok, if (ok) "密码已重置" else "重置失败"))
    }
}

@Serializable
public data class CreateAccountResponse(
    val ok: Boolean,
    val message: String,
    val account: AccountDto?,
)

private fun top.zoyn.xkbot.web.account.Account.toDto(): AccountDto = AccountDto(
    id = id,
    username = username,
    role = role,
    createdAt = createdAt,
    lastLoginAt = lastLoginAt,
)
