package top.zoyn.xkbot.web.route

import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.websocket.sendSerialized
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.LogStreamService

private val logger = LoggerFactory.getLogger("WebConsole.LogRoutes")

/**
 * 注册日志相关路由：
 * - `GET  /api/logs/recent?limit=N` 拉历史
 * - `WS   /ws/logs` 实时推送 + 启动时回放最近 N 条
 */
public fun Route.logRoutes(auth: TokenAuth, logStream: LogStreamService) {
    get("/api/logs/recent") {
        if (!auth.verify(call)) return@get
        val limit = call.request.queryParameters["limit"]?.toIntOrNull()?.coerceIn(1, logStream.bufferCapacity)
            ?: 200
        call.respond(logStream.recent(limit))
    }

    webSocket("/ws/logs") {
        // WS 升级时已经走过握手 HTTP 请求，校验 Authorization 头
        if (!auth.isValid(call)) {
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unauthorized"))
            return@webSocket
        }

        // 先回放最近 N 条历史
        for (event in logStream.recent()) {
            sendSerialized(event)
        }

        // 然后订阅实时流
        try {
            logStream.stream.collect { event ->
                sendSerialized(event)
            }
        } catch (t: Throwable) {
            // 客户端断开是正常情况，不打印 stack
            logger.debug("WS /ws/logs 已断开: {}", t.message)
        }
    }
}
