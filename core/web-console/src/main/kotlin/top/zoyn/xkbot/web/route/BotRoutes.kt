package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.BotConnectionService
import top.zoyn.xkbot.web.service.BotReconnectResult

/**
 * 注册 `/api/bots` 与 `/api/bots/{label}/reconnect`。
 *
 * - GET `/api/bots`：列出所有 OneBot 物理连接（含 sessionLabel / 心跳 / 是否在线）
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
