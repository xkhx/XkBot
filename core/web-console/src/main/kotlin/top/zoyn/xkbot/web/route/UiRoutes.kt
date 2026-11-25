package top.zoyn.xkbot.web.route

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import top.zoyn.xkbot.api.web.WebRole
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.auth.currentAccount
import top.zoyn.xkbot.web.plugin.WebUiRegistry

/** 把配置值规范化为 `shadow` / `iframe`；未知值按默认 `shadow`。 */
public fun normalizeIsolation(raw: String): String =
    if (raw.trim().equals("iframe", ignoreCase = true)) "iframe" else "shadow"

/** 当前账号的 Web 角色；未知角色按最低的 `user`。 */
internal fun io.ktor.server.application.ApplicationCall.webRole(): WebRole =
    WebRole.fromWire(currentAccount()?.role) ?: WebRole.USER

/** `GET /api/ui/manifest`（任意已登录账号，按角色过滤，API-CONTRACT §7.1）。 */
public fun Route.uiRoutes(auth: TokenAuth, registry: WebUiRegistry, pluginIsolation: String) {
    val forceIframe = normalizeIsolation(pluginIsolation) == "iframe"
    get("/api/ui/manifest") {
        if (!auth.verify(call)) return@get
        call.respond(registry.manifest(call.webRole(), forceIframe))
    }
}
