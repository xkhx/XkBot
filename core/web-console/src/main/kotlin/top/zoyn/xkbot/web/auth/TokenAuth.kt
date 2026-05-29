package top.zoyn.xkbot.web.auth

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.RoutingContext
import io.ktor.util.AttributeKey
import top.zoyn.xkbot.web.account.Account
import top.zoyn.xkbot.web.account.AccountStore

/**
 * Session 鉴权。
 *
 * 校验 `Authorization: Bearer <token>` 头或 `?token=<token>` query；token 通过
 * [AccountStore.lookupSession] 查 sessions 表，命中则把 [Account] 注入 [call] 的
 * attributes，业务路由可通过 [currentAccount] 取出。
 *
 * 设计要点:
 * - 不使用 Ktor 的 Authentication 插件，避免引入更多依赖；自己手写一个轻量校验
 * - 静态资源（不在 api 与 ws 路径下的）不走本拦截
 * - WebSocket 升级握手时 Authorization 头通常仍可携带
 *
 * @param accountStore 账号 / 会话存储
 * @param onAuthFailed 鉴权失败回调；可用于审计日志埋点。回调接收
 *  (path, remoteAddr) 两个参数；回调内不应抛异常
 * @param rateLimiter 可选的速率限制器；非 null 时鉴权失败会计数 + 超限返回 429
 */
public class TokenAuth(
    private val accountStore: AccountStore,
    private val onAuthFailed: ((path: String, remoteAddr: String) -> Unit)? = null,
    private val rateLimiter: LoginRateLimiter? = null,
) {

    public companion object {
        public val ATTR: AttributeKey<TokenAuth> = AttributeKey("xkbot.web.token-auth")

        /** Account 注入 key；通过 [currentAccount] 提取。 */
        public val ACCOUNT_KEY: AttributeKey<Account> = AttributeKey("xkbot.web.current-account")

        /** Session token 注入 key；登出 / 改密保留当前 session 用得到。 */
        public val SESSION_TOKEN_KEY: AttributeKey<String> = AttributeKey("xkbot.web.session-token")
    }

    /**
     * 仅校验 token，不修改响应。命中时把 Account 和 token 注入 attributes，业务可读。
     *
     * 同时支持两种载体：
     * - HTTP 请求头 `Authorization: Bearer <token>`（REST 接口推荐）
     * - URL query `?token=<token>`（WebSocket 兼容方案，因为浏览器 WS API 无法自定义请求头）
     */
    public fun isValid(call: ApplicationCall): Boolean {
        val token = extractToken(call) ?: return false
        val account = accountStore.lookupSession(token) ?: return false
        call.attributes.put(ACCOUNT_KEY, account)
        call.attributes.put(SESSION_TOKEN_KEY, token)
        return true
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
        rateLimiter?.recordFailure(remoteAddr)
        runCatching {
            onAuthFailed?.invoke(call.request.path(), remoteAddr)
        }
        call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Unauthorized", "path" to call.request.path()))
        return false
    }

    /**
     * 校验 token 并要求当前账号是 admin。
     *
     * - 未登录 → 401
     * - 已登录但非 admin → 403
     */
    public suspend fun verifyAdmin(call: ApplicationCall): Boolean {
        if (!verify(call)) return false
        val account = call.attributes.getOrNull(ACCOUNT_KEY)
        if (account == null || !account.isAdmin) {
            call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Forbidden", "message" to "需要管理员权限"))
            return false
        }
        return true
    }

    private fun extractToken(call: ApplicationCall): String? {
        val header = call.request.headers["Authorization"]
        if (header != null && header.startsWith("Bearer ", ignoreCase = true)) {
            return header.substring(7).trim().ifEmpty { null }
        }
        val queryToken = call.request.queryParameters["token"]
        return queryToken?.trim()?.ifEmpty { null }
    }
}

/**
 * 路由内取当前登录账号。前提：路由已经过 [TokenAuth.verify] 或 [TokenAuth.verifyAdmin]。
 * 若未鉴权直接调用本扩展，返回 null（业务路由应当先 verify 再调用）。
 */
public fun ApplicationCall.currentAccount(): Account? =
    attributes.getOrNull(TokenAuth.ACCOUNT_KEY)

/** 取当前 session token；未鉴权时为 null。 */
public fun ApplicationCall.currentSessionToken(): String? =
    attributes.getOrNull(TokenAuth.SESSION_TOKEN_KEY)

/** 路由中守卫：未通过 token 校验时短路返回。 */
public suspend fun RoutingContext.requireAuth(auth: TokenAuth): Boolean = auth.verify(call)
