package top.zoyn.xkbot.web.route

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.PluginService

/**
 * 注册 `/api/plugins`。
 */
public fun Route.pluginRoutes(auth: TokenAuth, pluginService: PluginService) {
    get("/api/plugins") {
        if (!auth.verify(call)) return@get
        call.respond(pluginService.list())
    }
}
