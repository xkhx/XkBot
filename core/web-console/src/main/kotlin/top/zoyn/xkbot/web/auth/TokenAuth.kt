package top.zoyn.xkbot.web.auth

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.routing.RoutingContext
import io.ktor.util.AttributeKey
import top.zoyn.xkbot.web.account.Account
import top.zoyn.xkbot.web.account.AccountStore
import java.util.concurrent.ConcurrentHashMap

/**
 * 鉴权失败原因，供 audit log 区分场景：
 *
 * - [IP_NOT_ALLOWED]：来源 IP 不在白名单，被第一道防线 403 拦下。这种条目通常来自
 *   公网扫描器，不构成实际安全风险（白名单已挡住）；运营在审计页可直接过滤掉
 * - [TOKEN_INVALID]：来源 IP 通过白名单，但 token 缺失 / 过期 / 不存在，401 拦下。
 *   这种条目更值得关注：可能是用户 token 过期，也可能是有人在白名单内尝试爆破
 */
public enum class AuthFailReason {
    IP_NOT_ALLOWED,
    TOKEN_INVALID,
}

/**
 * Session 鉴权 + 公网防护。
 *
 * 校验 `Authorization: Bearer <token>` 头或 `?token=<token>` query；token 通过
 * [AccountStore.lookupSession] 查 sessions 表，命中则把 [Account] 注入 [call] 的
 * attributes，业务路由可通过 [currentAccount] 取出。
 *
 * 公网防护链（[verify] 内按序执行）：
 * 1. **IP 白名单**：[ipAllowList] 非空时，不在名单内的来源直接 403（连鉴权 / 限流都不进），
 *    把扫描器挡在最外层
 * 2. **封禁 / 限流**：同一 IP 失败累计超阈值进入封禁期，或窗口内超限 → 429
 * 3. **token 校验**：失败计数 + 审计降噪回调 + 401
 *
 * 设计要点:
 * - 不使用 Ktor 的 Authentication 插件，避免引入更多依赖；自己手写一个轻量校验
 * - 限流 / 封禁按**纯客户端 IP**（剥掉端口）分桶，防止换端口绕过
 * - 审计回调做 (ip, path) 去重降噪，避免扫描器刷屏淹没真实告警
 *
 * @param accountStore 账号 / 会话存储
 * @param onAuthFailed 鉴权失败回调；可用于审计日志埋点。回调接收 (path, ip, reason) 三个参数；
 *  回调内不应抛异常。已做降噪：同一 (ip, path, reason) 在 [auditDedupMillis] 内只回调一次。
 *  `reason` 区分白名单拒绝 ([AuthFailReason.IP_NOT_ALLOWED]) 与 token 校验失败
 *  ([AuthFailReason.TOKEN_INVALID])，便于运营在审计页过滤
 * @param onIpBanned IP 被封禁瞬间的回调（首次跨过封禁阈值时触发），用于打安全告警
 * @param rateLimiter 可选的速率限制器；非 null 时鉴权失败会计数 + 超限 / 封禁返回 429
 * @param ipAllowChecker IP 白名单校验：返回 true 表示放行。默认 `{ true }`（不启用）。
 *  传入 [IpAllowStore.isAllowed]（动态白名单，命令可增删），其内部已处理"空=放行所有"
 *  与 loopback 永久放行语义
 * @param auditDedupMillis 审计降噪窗口（默认 60s）
 */
public class TokenAuth(
    private val accountStore: AccountStore,
    private val onAuthFailed: ((path: String, ip: String, reason: AuthFailReason) -> Unit)? = null,
    private val onIpBanned: ((ip: String) -> Unit)? = null,
    private val rateLimiter: LoginRateLimiter? = null,
    private val ipAllowChecker: (String) -> Boolean = { true },
    private val auditDedupMillis: Long = 60_000L,
) {

    public companion object {
        public val ATTR: AttributeKey<TokenAuth> = AttributeKey("xkbot.web.token-auth")

        /** Account 注入 key；通过 [currentAccount] 提取。 */
        public val ACCOUNT_KEY: AttributeKey<Account> = AttributeKey("xkbot.web.current-account")

        /** Session token 注入 key；登出 / 改密保留当前 session 用得到。 */
        public val SESSION_TOKEN_KEY: AttributeKey<String> = AttributeKey("xkbot.web.session-token")
    }

    /** 审计降噪：记最近一次对 (ip, path) 触发回调的时间戳。 */
    private val lastAuditAt = ConcurrentHashMap<String, Long>()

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

    /** 返回 true 表示通过；返回 false 表示已经回写 403 / 401 / 429，调用方应当短路。 */
    public suspend fun verify(call: ApplicationCall): Boolean {
        val ip = clientIp(call)

        // 1. IP 白名单：不在名单内直接 403，连 token / 限流都不暴露
        if (!ipAllowChecker(ip)) {
            maybeAudit(call.request.path(), ip, AuthFailReason.IP_NOT_ALLOWED)
            call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Forbidden"))
            return false
        }

        // 2. 封禁 / 限流：超限直接 429，不查 token，避免给攻击者反馈"token 是否对了"的信号
        if (rateLimiter != null && rateLimiter.isLimited(ip)) {
            call.respond(
                HttpStatusCode.TooManyRequests,
                mapOf(
                    "error" to "Too Many Requests",
                    "message" to "短时间内鉴权失败次数过多，请稍后重试",
                ),
            )
            return false
        }

        // 3. token 校验
        if (isValid(call)) return true

        val banned = rateLimiter?.recordFailure(ip) ?: false
        if (banned) {
            runCatching { onIpBanned?.invoke(ip) }
        }
        maybeAudit(call.request.path(), ip, AuthFailReason.TOKEN_INVALID)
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

    /**
     * 审计降噪：同一 (ip, path, reason) 在 [auditDedupMillis] 内只回调一次。
     * 避免扫描器对几十个端点连续打 401 / 403 把审计页刷爆、淹没真实异常。
     */
    private fun maybeAudit(path: String, ip: String, reason: AuthFailReason) {
        val cb = onAuthFailed ?: return
        val key = "$ip|$path|${reason.name}"
        val now = System.currentTimeMillis()
        val last = lastAuditAt[key]
        if (last != null && now - last < auditDedupMillis) return
        lastAuditAt[key] = now
        // 简单防膨胀：条目过多时清空（扫描器会打很多不同 path）
        if (lastAuditAt.size > 4096) lastAuditAt.clear()
        runCatching { cb(path, ip, reason) }
    }

    /**
     * 取纯客户端 IP（剥掉端口）。Ktor `request.local.remoteAddress` 通常形如
     * `1.2.3.4:54321`（IPv4）或 `[2001:db8::1]:54321`（IPv6）。
     *
     * 注意：若部署在反向代理后，这里拿到的是代理 IP；要按真实客户端 IP 限流需读
     * `X-Forwarded-For`（但该头可被伪造，仅在可信代理后才应采信），本实现不默认采信。
     */
    private fun clientIp(call: ApplicationCall): String {
        val raw = call.request.local.remoteAddress
        return stripPort(raw)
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
 * 从 `host:port` 形式剥出纯 host。处理三种形态：
 * - IPv4 `1.2.3.4:5678` → `1.2.3.4`
 * - IPv6 带方括号 `[2001:db8::1]:5678` → `2001:db8::1`
 * - 裸 IPv6 `2001:db8::1`（无端口，多冒号）→ 原样返回
 */
internal fun stripPort(addr: String): String {
    val s = addr.trim()
    if (s.startsWith("[")) {
        // [ipv6]:port
        val close = s.indexOf(']')
        if (close >= 0) return s.substring(1, close)
        return s
    }
    val firstColon = s.indexOf(':')
    val lastColon = s.lastIndexOf(':')
    return when {
        firstColon < 0 -> s // 无冒号：纯 IPv4 / hostname
        firstColon == lastColon -> s.substring(0, firstColon) // 单冒号：ipv4:port
        else -> s // 多冒号：裸 IPv6，无端口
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
