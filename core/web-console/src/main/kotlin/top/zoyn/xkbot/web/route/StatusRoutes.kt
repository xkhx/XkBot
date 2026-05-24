package top.zoyn.xkbot.web.route

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.StatusService

/**
 * 注册 `/api/status`。
 */
public fun Route.statusRoutes(auth: TokenAuth, statusService: StatusService) {
    get("/api/status") {
        if (!auth.verify(call)) return@get
        call.respond(statusService.snapshot())
    }
}
