package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.PluginActionResult
import top.zoyn.xkbot.web.service.PluginService

/**
 * 注册 `/api/plugins` 与 `/api/plugins/{id}/{action}`。
 *
 * - GET `/api/plugins`：列出已加载插件
 * - POST `/api/plugins/{id}/load`：加载新插件
 * - POST `/api/plugins/{id}/unload`：卸载插件
 * - POST `/api/plugins/{id}/reload`：重载插件
 *
 * 写操作约定：HTTP 状态码始终是 200（除非鉴权失败），业务结果体现在 body 的
 * `ok` 字段；这样前端用同一份代码渲染成功 / 失败 banner。`id` 缺失返回 400。
 */
public fun Route.pluginRoutes(auth: TokenAuth, pluginService: PluginService) {
    get("/api/plugins") {
        if (!auth.verify(call)) return@get
        call.respond(pluginService.list())
    }

    // 每个 jar 最近一次加载失败（API-CONTRACT §6）；字面路径优先于下面的 {id} 参数路由
    get("/api/plugins/failures") {
        if (!auth.verify(call)) return@get
        call.respond(pluginService.failures())
    }

    post("/api/plugins/{id}/load") {
        if (!auth.verifyAdmin(call)) return@post
        val id = call.parameters["id"]
        if (id.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, PluginActionResult(false, "缺少插件 id"))
            return@post
        }
        call.respond(pluginService.load(id))
    }

    post("/api/plugins/{id}/unload") {
        if (!auth.verifyAdmin(call)) return@post
        val id = call.parameters["id"]
        if (id.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, PluginActionResult(false, "缺少插件 id"))
            return@post
        }
        call.respond(pluginService.unload(id))
    }

    post("/api/plugins/{id}/reload") {
        if (!auth.verifyAdmin(call)) return@post
        val id = call.parameters["id"]
        if (id.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, PluginActionResult(false, "缺少插件 id"))
            return@post
        }
        call.respond(pluginService.reload(id))
    }
}
