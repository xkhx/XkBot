package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.GroupListResult
import top.zoyn.xkbot.web.service.GroupService
import top.zoyn.xkbot.web.service.SendGroupMessageRequest
import top.zoyn.xkbot.web.service.SendGroupMessageResult

/** 单条群消息的最大文本长度。超过的部分前端 / OneBot 都可能截断，提前在 API 层挡掉。 */
private const val GROUP_MESSAGE_MAX_LEN = 4500

/**
 * 注册 `/api/groups` 系列路由。
 *
 * - GET  `/api/groups/bots`                              已注册的 botId 列表，给前端选 bot
 * - GET  `/api/groups?bot=<id>`                          调对应 bot 的 `getGroupList`
 * - POST `/api/groups/{botId}/{groupId}/messages`        发送纯文本群消息（body: { text }）
 *
 * 业务结果统一 200；只有鉴权失败 / 路径或参数缺失 / 无法解析为 Long 时返回 400。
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

    post("/api/groups/{botId}/{groupId}/messages") {
        if (!auth.verifyAdmin(call)) return@post
        val botId = call.parameters["botId"]?.toLongOrNull()
        val groupId = call.parameters["groupId"]?.toLongOrNull()
        if (botId == null || groupId == null) {
            call.respond(
                HttpStatusCode.BadRequest,
                SendGroupMessageResult(false, "botId / groupId 必须是数字"),
            )
            return@post
        }
        val req = try {
            call.receive<SendGroupMessageRequest>()
        } catch (t: Throwable) {
            call.respond(
                HttpStatusCode.BadRequest,
                SendGroupMessageResult(false, "请求体格式错误: ${t.message}"),
            )
            return@post
        }
        val text = req.text
        if (text.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, SendGroupMessageResult(false, "消息不能为空"))
            return@post
        }
        if (text.length > GROUP_MESSAGE_MAX_LEN) {
            call.respond(
                HttpStatusCode.BadRequest,
                SendGroupMessageResult(false, "消息过长（最长 $GROUP_MESSAGE_MAX_LEN 字符）"),
            )
            return@post
        }
        call.respond(groupService.sendMessage(botId, groupId, text))
    }
}
