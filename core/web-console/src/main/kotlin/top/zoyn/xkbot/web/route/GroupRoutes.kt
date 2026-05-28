package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.GroupListResult
import top.zoyn.xkbot.web.service.GroupService

/**
 * 注册 `/api/groups` 与 `/api/groups/bots`。
 *
 * - GET `/api/groups/bots`：返回当前已注册的 botId 列表，给前端选 bot
 * - GET `/api/groups?bot=<id>`：调对应 bot 的 `getGroupList`，返回群列表 + ok/message
 *
 * 业务结果统一 200；只有鉴权失败 / `bot` 缺失 / 无法解析为 Long 时返回 400。
 */
public fun Route.groupRoutes(auth: TokenAuth, groupService: GroupService) {
    get("/api/groups/bots") {
        if (!auth.verify(call)) return@get
        call.respond(groupService.listBots())
    }

    get("/api/groups") {
        if (!auth.verify(call)) return@get
        val botParam = call.request.queryParameters["bot"]
        if (botParam.isNullOrBlank()) {
            call.respond(HttpStatusCode.BadRequest, GroupListResult(false, "缺少 bot 查询参数"))
            return@get
        }
        val botId = botParam.toLongOrNull()
        if (botId == null) {
            call.respond(HttpStatusCode.BadRequest, GroupListResult(false, "bot 参数必须是数字: $botParam"))
            return@get
        }
        call.respond(groupService.list(botId))
    }
}
