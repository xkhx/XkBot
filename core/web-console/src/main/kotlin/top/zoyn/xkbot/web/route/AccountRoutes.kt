package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import top.zoyn.xkbot.web.account.Account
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
 * 注册 `/api/accounts/...` 路由。**全部要求 admin 权限**（superadmin 自动满足）。
 *
 * - GET    `/api/accounts`                   列出所有账号
 * - POST   `/api/accounts`                   创建账号 { username, password, role }
 * - DELETE `/api/accounts/{id}`              删除账号；不能删自己 / 最后一个 superadmin
 * - POST   `/api/accounts/{id}/role`         升降角色 { role }；不能让最后一个 superadmin 降级
 * - POST   `/api/accounts/{id}/password`     重置他人密码 { newPassword }；同时清掉对方所有 session
 *
 * 三级权限规则：
 * - superadmin 可对任意账号增删 / 改角色 / 改密；可创建任意角色账号
 * - admin 仅能管理 user；不能创建 / 删除 / 修改 admin 与 superadmin
 * - 不可越级：操作者权限必须 **严格高于** 目标账号的权限（同级也不能互改）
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
        // 越级检查：operator 必须能创建该角色（rank 严格大于）
        if (!canCreateRole(operator, req.role)) {
            val msg = "无权创建 ${req.role} 角色账号；当前权限 ${operator.role} 只能创建权限更低的角色"
            auditLogService.record(
                source = "web", type = "account.create",
                target = "operator=${operator.username} target=${req.username} role=${req.role}",
                ok = false, message = msg,
            )
            call.respond(HttpStatusCode.Forbidden, CreateAccountResponse(false, msg, null))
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
        // 越级检查：仅能删除权限严格低于自己的账号（admin 不能删 admin / superadmin）
        if (!canManage(operator, target)) {
            val msg = "无权删除该账号：${operator.role} 不能操作 ${target.role}"
            auditLogService.record(
                source = "web", type = "account.delete",
                target = "operator=${operator.username} target=${target.username}",
                ok = false, message = msg,
            )
            call.respond(HttpStatusCode.Forbidden, AccountActionResult(false, msg))
            return@delete
        }
        // 防自锁：不能删掉最后一个 superadmin（admin 没有此约束，因为可以再升级一个 user）
        if (target.isSuperadmin && accountStore.countSuperadmins() <= 1) {
            call.respond(AccountActionResult(false, "不能删除最后一个超级管理员账号"))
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
        // 越级检查 1：操作者必须有权管理目标
        if (!canManage(operator, target)) {
            val msg = "无权修改该账号的角色：${operator.role} 不能操作 ${target.role}"
            auditLogService.record(
                source = "web", type = "account.role",
                target = "operator=${operator.username} target=${target.username} from=${target.role} to=${req.role}",
                ok = false, message = msg,
            )
            call.respond(HttpStatusCode.Forbidden, AccountActionResult(false, msg))
            return@post
        }
        // 越级检查 2：不能把账号提到自己同级或更高（admin 不能升 user 为 admin / superadmin）
        if (!canCreateRole(operator, req.role)) {
            val msg = "无权设置 ${req.role} 角色：${operator.role} 只能赋予权限更低的角色"
            auditLogService.record(
                source = "web", type = "account.role",
                target = "operator=${operator.username} target=${target.username} from=${target.role} to=${req.role}",
                ok = false, message = msg,
            )
            call.respond(HttpStatusCode.Forbidden, AccountActionResult(false, msg))
            return@post
        }
        // 防自锁：最后一个 superadmin 想降级 → 拒绝
        if (target.isSuperadmin && req.role != AccountStore.ROLE_SUPERADMIN && accountStore.countSuperadmins() <= 1) {
            call.respond(AccountActionResult(false, "不能降级最后一个超级管理员账号"))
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
        // 越级检查：admin 不能重置 admin / superadmin 的密码
        if (!canManage(operator, target)) {
            val msg = "无权重置该账号密码：${operator.role} 不能操作 ${target.role}"
            auditLogService.record(
                source = "web", type = "account.password",
                target = "operator=${operator.username} target=${target.username}",
                ok = false, message = msg,
            )
            call.respond(HttpStatusCode.Forbidden, AccountActionResult(false, msg))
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

/**
 * [operator] 是否有权对 [target] 做删除 / 改角色 / 改密操作。
 *
 * 规则：operator 的角色 rank 必须**严格大于** target——同级不能互相操作（防 admin 互玩、
 * superadmin 互管）。例外：自己改自己密码走另一条路径 `/api/auth/password`，不经此判断。
 */
private fun canManage(operator: Account, target: Account): Boolean {
    val opRank = AccountStore.ROLE_RANK[operator.role] ?: 0
    val targetRank = AccountStore.ROLE_RANK[target.role] ?: 0
    return opRank > targetRank
}

/**
 * [operator] 是否有权创建 / 升降一个账号到 [role] 角色。
 *
 * 规则：operator 角色 rank 必须**严格大于** [role]，**例外**：superadmin 可赋予
 * superadmin（顶级要能扩容，否则全局只能存在 1 个 superadmin 永远无法新增同级）。
 *
 * 即 admin 只能创建 user；superadmin 可创建 user / admin / superadmin。
 *
 * 注意 [canManage] 始终用"严格大于"——是"操作目标账号"的权限；本函数是"赋予角色"。
 * 两者一起用才完整：先 canManage(op, target) 再 canCreateRole(op, newRole)。
 */
private fun canCreateRole(operator: Account, role: String): Boolean {
    val opRank = AccountStore.ROLE_RANK[operator.role] ?: 0
    val targetRank = AccountStore.ROLE_RANK[role] ?: 0
    if (opRank > targetRank) return true
    // 顶级例外：superadmin 可赋予 superadmin
    return operator.isSuperadmin && role == AccountStore.ROLE_SUPERADMIN
}

private fun Account.toDto(): AccountDto = AccountDto(
    id = id,
    username = username,
    role = role,
    createdAt = createdAt,
    lastLoginAt = lastLoginAt,
)
