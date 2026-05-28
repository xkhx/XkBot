package top.zoyn.xkbot.web.route

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.CooldownService

/**
 * 注册 `GET /api/cooldowns`：返回当前所有 active 内联冷却规则的快照。
 */
public fun Route.cooldownRoutes(auth: TokenAuth, cooldownService: CooldownService) {
    get("/api/cooldowns") {
        if (!auth.verify(call)) return@get
        call.respond(cooldownService.snapshot())
    }
}
