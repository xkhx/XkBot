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

    /** Cookie 鉴权的写请求 / WebSocket 握手 Origin 不匹配（API-CONTRACT §1.2），403 拦下。 */
    ORIGIN_MISMATCH,
}

/**
 * Session 鉴权 + 公网防护。
 *
 * 凭据读取顺序（API-CONTRACT §1.1）：`Authorization: Bearer <token>` → Cookie `__Host-xk_session`
 * → Cookie `xk_session` → 旧版兼容的 `?token=<token>` query。token 通过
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
 * - 限流 / 封禁 / 审计按 [ClientAddressResolver] 解析出的**真实客户端 IP** 分桶（可信代理后读转发头）
 * - 审计回调做 (ip, path) 去重降噪，避免扫描器刷屏淹没真实告警
 *
 * @param accountStore 账号 / 会话存储
 * @param onAuthFailed 鉴权失败回调；可用于审计日志埋点。回调接收 (path, ip, reason) 三个参数；
 *  回调内不应抛异常。已做降噪：同一 (ip, path, reason) 在 [auditDedupMillis] 内只回调一次。
 *  `reason` 区分白名单拒绝 ([AuthFailReason.IP_NOT_ALLOWED]) 与 token 校验失败
 *  ([AuthFailReason.TOKEN_INVALID])，便于运营在审计页过滤
 * @param onIpBanned IP 被封禁瞬间的回调（首次跨过封禁阈值时触发），用于打安全告警
 * @param rateLimiter 可选的速率限制器；非 null 时鉴权失败会计数 + 超限 / 封禁返回 429。
 *  会话探测（[SESSION_PROBE_PATH]）与「带了凭据但会话不存在」的请求只审计、不计数，
 *  见 [verify] 的说明
 * @param ipAllowChecker IP 白名单校验：返回 true 表示放行。默认 `{ true }`（不启用）。
 *  传入 [IpAllowStore.isAllowed]（动态白名单，命令可增删），其内部已处理"空=放行所有"
 *  与 loopback 永久放行语义
 * @param auditDedupMillis 审计降噪窗口（默认 60s）
 * @param addressResolver 客户端地址解析器；默认不信任任何代理（等价于直接用 TCP 对端地址）
 */
public class TokenAuth(
    private val accountStore: AccountStore,
    private val onAuthFailed: ((path: String, ip: String, reason: AuthFailReason) -> Unit)? = null,
    private val onIpBanned: ((ip: String) -> Unit)? = null,
    private val rateLimiter: LoginRateLimiter? = null,
    private val ipAllowChecker: (String) -> Boolean = { true },
    private val auditDedupMillis: Long = 60_000L,
    public val addressResolver: ClientAddressResolver = ClientAddressResolver(),
) {

    public companion object {
        public val ATTR: AttributeKey<TokenAuth> = AttributeKey("xkbot.web.token-auth")

        /** Account 注入 key；通过 [currentAccount] 提取。 */
        public val ACCOUNT_KEY: AttributeKey<Account> = AttributeKey("xkbot.web.current-account")

        /** 会话探测接口（前端守卫用它判断「当前登录了吗」）：未登录是正常结果，不算鉴权失败。 */
        public const val SESSION_PROBE_PATH: String = "/api/auth/me"

        /** Session token 注入 key；登出 / 改密保留当前 session 用得到。 */
        public val SESSION_TOKEN_KEY: AttributeKey<String> = AttributeKey("xkbot.web.session-token")

        /** 本次请求是否通过 Cookie 鉴权（Origin 校验只对 Cookie 鉴权的写请求强制）。 */
        public val AUTH_VIA_COOKIE_KEY: AttributeKey<Boolean> = AttributeKey("xkbot.web.auth-via-cookie")

        /** 已做过一次凭据查询的标记，避免同一请求重复查库。 */
        private val CHECKED_KEY: AttributeKey<Boolean> = AttributeKey("xkbot.web.auth-checked")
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
        // 同一请求只查一次库：routing 拦截器预解析过的结果直接复用
        if (call.attributes.getOrNull(CHECKED_KEY) == true) {
            return call.attributes.getOrNull(ACCOUNT_KEY) != null
        }
        call.attributes.put(CHECKED_KEY, true)
        val credential = extractCredential(call) ?: return false
        val account = accountStore.lookupSession(credential.token) ?: return false
        call.attributes.put(ACCOUNT_KEY, account)
        call.attributes.put(SESSION_TOKEN_KEY, credential.token)
        call.attributes.put(AUTH_VIA_COOKIE_KEY, credential.viaCookie)
        return true
    }

    /**
     * 不计失败、不回写响应地解析当前账号（routing 拦截器用：Origin 校验 + 审计 actor）。
     * 没有凭据或凭据无效返回 null；结果缓存到 attributes，后续 [verify] 不会重复查库。
     */
    public fun peekAccount(call: ApplicationCall): Account? =
        if (isValid(call)) call.attributes.getOrNull(ACCOUNT_KEY) else null

    /** 本请求是否通过 Cookie 鉴权（需先经过 [isValid] / [peekAccount] / [verify]）。 */
    public fun isCookieAuth(call: ApplicationCall): Boolean =
        call.attributes.getOrNull(AUTH_VIA_COOKIE_KEY) == true

    /** 本请求的客户端地址解析结果。 */
    public fun clientAddress(call: ApplicationCall): ClientAddress = addressResolver.resolve(call)

    /** 报告一次 Origin 校验失败（走与鉴权失败相同的审计降噪）。 */
    public fun reportOriginMismatch(call: ApplicationCall) {
        maybeAudit(call.request.path(), clientIp(call), AuthFailReason.ORIGIN_MISMATCH)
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

        // 未通过时区分三种情形，避免把正常行为当成攻击：
        // - 会话探测（[SESSION_PROBE_PATH]）：登录页 / 外壳问「登录了吗」，未登录是正常答案 →
        //   不写审计、不计入限流
        // - 带了凭据但查不到：浏览器里的旧 Cookie / 过期 Bearer，用户自己也会遇到 →
        //   只写审计（便于发现被顶号 / 扫 token），不计入限流，避免用户把自己 429 / 封禁
        // - 完全没带凭据：扫描器、脚本探测 → 审计 + 计入限流
        val probe = call.request.path().trimEnd('/') == SESSION_PROBE_PATH
        val hasCredential = extractCredential(call) != null
        val banned = if (!probe && !hasCredential) rateLimiter?.recordFailure(ip) ?: false else false
        if (banned) {
            runCatching { onIpBanned?.invoke(ip) }
        }
        if (!probe) maybeAudit(call.request.path(), ip, AuthFailReason.TOKEN_INVALID)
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
     * 真实客户端 IP（不带端口），由 [ClientAddressResolver] 解析：只有 TCP 对端是可信代理时
     * 才采信转发头，否则就是 TCP 对端地址。
     */
    public fun clientIp(call: ApplicationCall): String = addressResolver.resolve(call).ip

    private class Credential(val token: String, val viaCookie: Boolean)

    private fun extractCredential(call: ApplicationCall): Credential? {
        val header = call.request.headers["Authorization"]
        if (header != null && header.startsWith("Bearer ", ignoreCase = true)) {
            val t = header.substring(7).trim()
            if (t.isNotEmpty()) return Credential(t, viaCookie = false)
        }
        for (name in SessionCookies.READ_ORDER) {
            val v = call.request.cookies.rawCookies[name]?.trim()
            if (!v.isNullOrEmpty()) return Credential(v, viaCookie = true)
        }
        // 旧版兼容：WebSocket 曾经用 ?token= 传 token（浏览器 WS API 不能自定义头）。新前端走 Cookie
        val queryToken = call.request.queryParameters["token"]?.trim()
        return if (queryToken.isNullOrEmpty()) null else Credential(queryToken, viaCookie = false)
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
