package top.zoyn.xkbot.web.route

import io.ktor.server.routing.Route
import io.ktor.server.websocket.sendSerialized
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.event.EventHub
import top.zoyn.xkbot.web.event.TopicFilter

private val logger = LoggerFactory.getLogger("WebConsole.EventRoutes")

/**
 * `WS /ws/events?topics=a,b,plugin.signin.*`（API-CONTRACT §3）。
 *
 * - 鉴权同 `/ws/logs`（Cookie 或 Bearer）；Origin 已由 routing 拦截器在握手阶段校验
 * - 服务端只推送 [top.zoyn.xkbot.web.event.EventFrame]，客户端发来的消息一律丢弃
 * - `topics` 省略 = 全部主题；`*` 只能出现在末段（见 [TopicFilter]）
 */
public fun Route.eventRoutes(auth: TokenAuth, eventHub: EventHub) {
    webSocket("/ws/events") {
        if (!auth.isValid(call)) {
            close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unauthorized"))
            return@webSocket
        }
        val filter = TopicFilter.parse(call.request.queryParameters["topics"])
        // 推送协程：订阅事件流写给客户端；客户端断开时随会话一起取消
        val pusher = launch {
            try {
                eventHub.subscribe(filter).collect { frame -> sendSerialized(frame) }
            } catch (t: Throwable) {
                logger.debug("WS /ws/events 推送结束: {}", t.message)
            }
        }
        try {
            // 只消费（丢弃）客户端帧，用于感知断开
            for (@Suppress("UNUSED_VARIABLE") ignored in incoming) Unit
        } finally {
            pusher.cancel()
        }
    }
}
