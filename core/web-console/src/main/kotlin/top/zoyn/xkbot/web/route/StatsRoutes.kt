package top.zoyn.xkbot.web.route

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.CommandStatsService

/**
 * 注册 `/api/stats`。
 */
public fun Route.statsRoutes(auth: TokenAuth, statsService: CommandStatsService) {
    get("/api/stats") {
        if (!auth.verify(call)) return@get
        call.respond(statsService.snapshot())
    }
}
