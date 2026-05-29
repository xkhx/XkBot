package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.CommandExecService
import top.zoyn.xkbot.web.service.ExecCommandRequest

/**
 * 注册 `POST /api/exec`：用 admin token 鉴权后以控制台权限执行命令。
 *
 * Body: `{"payload": "plugin list"}`（不需要带 `/` 前缀）。
 * 业务结果统一 200，结构化输出在 body 里；只有鉴权失败 / payload 缺失时返回 400。
 *
 * **权限**：执行路径走 `ConsoleCommandSource`，`hasPermission` 永真 = OP 权限，
 * 因此**必须 admin** 才能调用，否则普通用户即可执行任意控制台命令（等效 RCE）。
 */
public fun Route.commandExecRoutes(auth: TokenAuth, service: CommandExecService) {
    post("/api/exec") {
        if (!auth.verifyAdmin(call)) return@post
        val req = try {
            call.receive<ExecCommandRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "请求体格式错误: ${t.message}"))
            return@post
        }
        if (req.payload.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "payload 不能为空"))
            return@post
        }
        call.respond(service.execute(req.payload))
    }
}
