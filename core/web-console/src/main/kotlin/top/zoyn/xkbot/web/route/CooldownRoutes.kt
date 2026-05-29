package top.zoyn.xkbot.web.route

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.CooldownActionResult
import top.zoyn.xkbot.web.service.CooldownService

/** 重置单桶请求体。冷却 key 含 `:`，放 path 不安全，走 body 传。 */
@Serializable
public data class ResetCooldownEntryRequest(val rule: String, val keyEncoded: String)

/** 重置整条规则请求体。 */
@Serializable
public data class ResetCooldownRuleRequest(val rule: String)

/**
 * 注册 `/api/cooldowns` 系列路由。
 *
 * - GET  `/api/cooldowns`              当前所有 active 内联冷却规则快照
 * - POST `/api/cooldowns/reset-entry`  清单个桶 { rule, keyEncoded }
 * - POST `/api/cooldowns/reset-rule`   清整条规则 { rule }
 * - POST `/api/cooldowns/reset-all`    清空全部冷却
 *
 * 业务结果统一 200；只在鉴权 / body 解析失败时返回 4xx。
 */
public fun Route.cooldownRoutes(auth: TokenAuth, cooldownService: CooldownService) {
    get("/api/cooldowns") {
        if (!auth.verify(call)) return@get
        call.respond(cooldownService.snapshot())
    }

    post("/api/cooldowns/reset-entry") {
        if (!auth.verifyAdmin(call)) return@post
        val req = try {
            call.receive<ResetCooldownEntryRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, CooldownActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        if (req.rule.isBlank() || req.keyEncoded.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, CooldownActionResult(false, "rule / keyEncoded 不能为空"))
            return@post
        }
        call.respond(cooldownService.resetEntry(req.rule, req.keyEncoded))
    }

    post("/api/cooldowns/reset-rule") {
        if (!auth.verifyAdmin(call)) return@post
        val req = try {
            call.receive<ResetCooldownRuleRequest>()
        } catch (t: Throwable) {
            call.respond(HttpStatusCode.BadRequest, CooldownActionResult(false, "请求体格式错误: ${t.message}"))
            return@post
        }
        if (req.rule.isBlank()) {
            call.respond(HttpStatusCode.BadRequest, CooldownActionResult(false, "rule 不能为空"))
            return@post
        }
        call.respond(cooldownService.resetRule(req.rule))
    }

    post("/api/cooldowns/reset-all") {
        if (!auth.verifyAdmin(call)) return@post
        call.respond(cooldownService.resetAll())
    }
}
