package top.zoyn.xkbot.web.auth

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.RoutingContext
import io.ktor.util.AttributeKey

/**
 * Token 认证。
 *
 * 校验 `Authorization: Bearer <token>` 头；不匹配返回 401。
 *
 * 设计要点:
 * - 不使用 Ktor 的 Authentication 插件，避免引入更多依赖；自己手写一个轻量校验
 * - 静态资源（不在 api 与 ws 路径下的）不走本拦截
 * - WebSocket 升级握手时 Authorization 头通常仍可携带
 *
 * @param expectedToken 预期 admin token
 * @param onAuthFailed 鉴权失败回调；可用于审计日志埋点。回调接收
 *  (path, remoteAddr) 两个参数；回调内不应抛异常
 * @param rateLimiter 可选的速率限制器；非 null 时鉴权失败会计数 + 超限返回 429
 */
public class TokenAuth(
    private val expectedToken: String,
    private val onAuthFailed: ((path: String, remoteAddr: String) -> Unit)? = null,
    private val rateLimiter: LoginRateLimiter? = null,
) {

    public companion object {
        public val ATTR: AttributeKey<TokenAuth> = AttributeKey("xkbot.web.token-auth")

        private fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var result = 0
            for (i in a.indices) {
                result = result or (a[i].code xor b[i].code)
            }
            return result == 0
        }
    }

    /**
     * 仅校验 token，不修改响应。
     *
     * 同时支持两种载体：
     * - HTTP 请求头 `Authorization: Bearer <token>`（REST 接口推荐）
     * - URL query `?token=<token>`（WebSocket 兼容方案，因为浏览器 WS API 无法自定义请求头）
     */
    public fun isValid(call: ApplicationCall): Boolean {
        // 优先 Authorization 头
        val header = call.request.headers["Authorization"]
        if (header != null && header.startsWith("Bearer ", ignoreCase = true)) {
            val token = header.substring(7).trim()
            return constantTimeEquals(token, expectedToken)
        }
        // fallback 到 query token
        val queryToken = call.request.queryParameters["token"]
        if (queryToken != null) {
            return constantTimeEquals(queryToken, expectedToken)
        }
        return false
    }

    /** 返回 true 表示通过；返回 false 表示已经回写 401 / 429，调用方应当短路。 */
    public suspend fun verify(call: ApplicationCall): Boolean {
        val remoteAddr = call.request.local.remoteAddress
        // 速率限制：超限直接 429，不查 token，避免给攻击者反馈"token 是否对了"的信号
        if (rateLimiter != null && rateLimiter.isLimited(remoteAddr)) {
            call.respond(
                HttpStatusCode.TooManyRequests,
                mapOf(
                    "error" to "Too Many Requests",
                    "message" to "短时间内鉴权失败次数过多，请稍后重试",
                ),
            )
            return false
        }
        if (isValid(call)) return true
        // 鉴权失败：先计数（即便没装 rateLimiter，回调也仍触发审计）
        rateLimiter?.recordFailure(remoteAddr)
        runCatching {
            onAuthFailed?.invoke(call.request.path(), remoteAddr)
        }
        call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Unauthorized", "path" to call.request.path()))
        return false
    }
}

/**
 * 路由中守卫：未通过 token 校验时短路返回。
 */
public suspend fun RoutingContext.requireAuth(auth: TokenAuth): Boolean = auth.verify(call)
