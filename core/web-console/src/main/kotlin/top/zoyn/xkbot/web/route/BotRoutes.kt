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
import top.zoyn.xkbot.web.service.BotConnectionService
import top.zoyn.xkbot.web.service.BotProfileActionResult
import top.zoyn.xkbot.web.service.BotProfileRequest
import top.zoyn.xkbot.web.service.BotReconnectResult

/**
 * 注册 `/api/bots` 与 `/api/bots/{label}/reconnect`。
 *
 * - GET `/api/bots`：列出所有 OneBot 物理连接（含 sessionLabel / 心跳 / 是否在线）
 * - GET/POST `/api/bots/profiles`：读取 / 新增持久化连接配置（写操作仅 admin）
 * - PUT/DELETE `/api/bots/profiles/{id}`：更新 / 删除配置（写操作仅 admin）
 * - POST `/api/bots/{label}/reconnect`：主动重连指定连接（仅正向 WS 支持）
 *
 * `label` 即连接的 sessionLabel，路径参数会被 URL 解码；调用方需 encode 一次。
 * 业务结果统一 200 + body 里 `ok` 字段；只在鉴权失败 / 缺参数时返回非 200。
 */
public fun Route.botRoutes(auth: TokenAuth, botService: BotConnectionService) {
    get("/api/bots") {
        if (!auth.verify(call)) return@get
        call.respond(botService.list())
    }

    get("/api/bots/profiles") {
        if (!auth.verify(call)) return@get
        call.respond(botService.profiles())
    }

    post("/api/bots/profiles") {
        if (!auth.verifyAdmin(call)) return@post
        call.respond(botService.createProfile(call.receive<BotProfileRequest>()))
    }

    put("/api/bots/profiles/{id}") {
        if (!auth.verifyAdmin(call)) return@put
        val id = call.parameters["id"]
        if (id.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, BotProfileActionResult(false, "缺少连接 profile id"))
            return@put
        }
        call.respond(botService.updateProfile(id, call.receive<BotProfileRequest>()))
    }

    delete("/api/bots/profiles/{id}") {
        if (!auth.verifyAdmin(call)) return@delete
        val id = call.parameters["id"]
        if (id.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, BotProfileActionResult(false, "缺少连接 profile id"))
            return@delete
        }
        call.respond(botService.deleteProfile(id))
    }

    post("/api/bots/{label}/reconnect") {
        if (!auth.verifyAdmin(call)) return@post
        val label = call.parameters["label"]
        if (label.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, BotReconnectResult(false, "缺少连接 sessionLabel"))
            return@post
        }
        call.respond(botService.reconnect(label))
    }
}
