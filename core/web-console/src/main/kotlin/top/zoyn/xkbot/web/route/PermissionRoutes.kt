package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.CheckRequest
import top.zoyn.xkbot.web.service.CreateGroupRequest
import top.zoyn.xkbot.web.service.PermissionActionResult
import top.zoyn.xkbot.web.service.PermissionWebService
import top.zoyn.xkbot.web.service.SetInheritanceRequest
import top.zoyn.xkbot.web.service.SetNodeRequest
import top.zoyn.xkbot.web.service.UpdateGroupRequest

/**
 * 注册权限管理面板路由。
 *
 * - GET  `/api/permissions/status`                          provider 当前状态
 * - GET  `/api/permissions/users/{qq}`                      用户概要（主组）
 * - GET  `/api/permissions/users/{qq}/nodes`                列出用户权限节点
 * - POST `/api/permissions/users/{qq}/nodes`                写入 / 取消用户权限节点
 * - GET  `/api/permissions/users/{qq}/inheritance`          列出用户已加入的父组
 * - POST `/api/permissions/users/{qq}/inheritance`          加入 / 解除用户继承
 * - GET  `/api/permissions/groups`                          列出所有组
 * - POST `/api/permissions/groups`                          创建组
 * - PUT  `/api/permissions/groups/{name}`                   修改显示名 / 权重
 * - DELETE `/api/permissions/groups/{name}`                 删除组
 * - GET  `/api/permissions/groups/{name}/nodes`             列出组权限节点
 * - POST `/api/permissions/groups/{name}/nodes`             写入 / 取消组权限节点
 * - GET  `/api/permissions/groups/{name}/inheritance`       列出组已加入的父组
 * - POST `/api/permissions/groups/{name}/inheritance`       加入 / 解除组继承
 * - GET  `/api/permissions/groups/{name}/members`           列出直接成员
 * - POST `/api/permissions/check`                           判定解释
 *
 * 业务结果统一 200，写操作的 ok/message 在 body；只在鉴权 / 参数校验失败时返回 400。
 */
public fun Route.permissionRoutes(auth: TokenAuth, service: PermissionWebService) {
    get("/api/permissions/status") {
        if (!auth.verify(call)) return@get
        call.respond(service.status())
    }

    get("/api/permissions/users/{qq}") {
        if (!auth.verify(call)) return@get
        val qq = call.parameters["qq"]?.toLongOrNull()
        if (qq == null) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "qq 必须是数字"))
            return@get
        }
        call.respond(service.getUser(qq))
    }

    get("/api/permissions/users/{qq}/nodes") {
        if (!auth.verify(call)) return@get
        val qq = call.parameters["qq"]?.toLongOrNull()
        if (qq == null) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "qq 必须是数字"))
            return@get
        }
        call.respond(service.listUserNodes(qq))
    }

    post("/api/permissions/users/{qq}/nodes") {
        if (!auth.verifyAdmin(call)) return@post
        val qq = call.parameters["qq"]?.toLongOrNull()
        if (qq == null) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "qq 必须是数字"))
            return@post
        }
        val req = try {
            call.receive<SetNodeRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        if (req.node.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "node 不能为空"))
            return@post
        }
        call.respond(service.setUserNode(qq, req))
    }

    get("/api/permissions/users/{qq}/inheritance") {
        if (!auth.verify(call)) return@get
        val qq = call.parameters["qq"]?.toLongOrNull()
        if (qq == null) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "qq 必须是数字"))
            return@get
        }
        call.respond(service.listUserInheritance(qq))
    }

    post("/api/permissions/users/{qq}/inheritance") {
        if (!auth.verifyAdmin(call)) return@post
        val qq = call.parameters["qq"]?.toLongOrNull()
        if (qq == null) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "qq 必须是数字"))
            return@post
        }
        val req = try {
            call.receive<SetInheritanceRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        if (req.parent.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "parent 不能为空"))
            return@post
        }
        call.respond(service.setUserInheritance(qq, req))
    }

    get("/api/permissions/groups") {
        if (!auth.verify(call)) return@get
        call.respond(service.listGroups())
    }

    get("/api/permissions/groups/{name}/nodes") {
        if (!auth.verify(call)) return@get
        val name = call.parameters["name"]
        if (name.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "缺少 group name"))
            return@get
        }
        call.respond(service.listGroupNodes(name))
    }

    post("/api/permissions/groups/{name}/nodes") {
        if (!auth.verifyAdmin(call)) return@post
        val name = call.parameters["name"]
        if (name.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "缺少 group name"))
            return@post
        }
        val req = try {
            call.receive<SetNodeRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        if (req.node.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "node 不能为空"))
            return@post
        }
        call.respond(service.setGroupNode(name, req))
    }

    get("/api/permissions/groups/{name}/inheritance") {
        if (!auth.verify(call)) return@get
        val name = call.parameters["name"]
        if (name.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "缺少 group name"))
            return@get
        }
        call.respond(service.listGroupInheritance(name))
    }

    post("/api/permissions/groups/{name}/inheritance") {
        if (!auth.verifyAdmin(call)) return@post
        val name = call.parameters["name"]
        if (name.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "缺少 group name"))
            return@post
        }
        val req = try {
            call.receive<SetInheritanceRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        if (req.parent.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "parent 不能为空"))
            return@post
        }
        call.respond(service.setGroupInheritance(name, req))
    }

    post("/api/permissions/groups") {
        if (!auth.verifyAdmin(call)) return@post
        val req = try {
            call.receive<CreateGroupRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        if (req.name.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "name 不能为空"))
            return@post
        }
        call.respond(service.createGroup(req))
    }

    put("/api/permissions/groups/{name}") {
        if (!auth.verifyAdmin(call)) return@put
        val name = call.parameters["name"]
        if (name.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "缺少 group name"))
            return@put
        }
        val req = try {
            call.receive<UpdateGroupRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "请求体格式错误: ${t.message}"))
            return@put
        }
        call.respond(service.updateGroup(name, req))
    }

    delete("/api/permissions/groups/{name}") {
        if (!auth.verifyAdmin(call)) return@delete
        val name = call.parameters["name"]
        if (name.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, PermissionActionResult(false, "缺少 group name"))
            return@delete
        }
        call.respond(service.deleteGroup(name))
    }

    get("/api/permissions/groups/{name}/members") {
        if (!auth.verify(call)) return@get
        val name = call.parameters["name"]
        if (name.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "缺少 group name"))
            return@get
        }
        call.respond(service.groupMembers(name))
    }

    post("/api/permissions/check") {
        if (!auth.verify(call)) return@post
        val req = try {
            call.receive<CheckRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "请求体格式错误: ${t.message}"))
            return@post
        }
        if (req.node.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "node 不能为空"))
            return@post
        }
        val result = service.check(req)
            ?: run {
                call.respond(
                    HttpStatusCode.OK,
                    mapOf("error" to "当前权限提供者不支持判定解释（permission.provider 请设为 xkperm）"),
                )
                return@post
            }
        call.respond(result)
    }
}
