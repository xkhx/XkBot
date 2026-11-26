package top.zoyn.xkbot.web

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.hooks.ResponseBodyReadyForSend
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import top.zoyn.xkbot.web.auth.ClientAddressResolver
import top.zoyn.xkbot.web.auth.EntryGate
import top.zoyn.xkbot.web.auth.OriginPolicy
import top.zoyn.xkbot.web.auth.TokenAuth
import top.zoyn.xkbot.web.service.AuditActor
import top.zoyn.xkbot.web.service.DeploymentStats

/**
 * 响应头策略（API-CONTRACT §1.4 / §1.6），按路径前缀决定。
 */
internal object ResponseHeaderPolicy {
    const val NO_STORE = "no-store"
    const val IMMUTABLE = "public, max-age=31536000, immutable"
    const val SHORT = "public, max-age=3600"

    const val SPA_CSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; " +
        "img-src 'self' data: blob:; connect-src 'self'; frame-src 'self'; frame-ancestors 'none'; " +
        "base-uri 'self'; object-src 'none'"
    const val FRAME_SELF_CSP = "frame-ancestors 'self'"

    /**
     * `/plugin-frame.html`（IFRAME 隔离宿主）的 CSP：插件只经 postMessage 与宿主通信，
     * 因此 `connect-src 'none'`；脚本只能来自本站（`/plugin-frame.js` 与 `/plugin-assets/`）。
     * 页面自带内联 `<style>`，插件也可能注入样式，故保留 `style-src 'unsafe-inline'`。
     * `web-console.dev-overrides` 尚未实现；实现后需在 `script-src` 追加 dev server origin。
     */
    const val PLUGIN_FRAME_CSP = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; " +
        "img-src 'self' data: blob:; font-src 'self' data:; connect-src 'none'; object-src 'none'; " +
        "base-uri 'none'; frame-ancestors 'self'"
    const val HSTS = "max-age=31536000"

    /**
     * 成功响应的 `Cache-Control`：
     * - `/api/` 与 `/ws/` 下全部路径、SPA 回退的 `index.html`（含 `/` 与所有不带扩展名的路径）：`no-store`
     * - `/assets/` 与 `/plugin-assets/` 下全部路径：一年 immutable
     * - 其他带扩展名的静态文件：一小时
     */
    fun cacheControl(path: String): String = when {
        path.startsWith("/api/") || path == "/api" || path.startsWith("/ws/") -> NO_STORE
        path.startsWith("/assets/") || path.startsWith("/plugin-assets/") -> IMMUTABLE
        isSpaFallback(path) -> NO_STORE
        else -> SHORT
    }

    fun csp(path: String): String = when {
        path == "/plugin-frame.html" -> PLUGIN_FRAME_CSP
        path.startsWith("/plugin-assets/") -> FRAME_SELF_CSP
        else -> SPA_CSP
    }

    private fun isSpaFallback(path: String): Boolean {
        val last = path.substringAfterLast('/')
        return !last.contains('.') || last == "index.html"
    }
}

/**
 * 统一安全响应头 + 部署统计插件。
 *
 * - 每个请求：解析 [ClientAddressResolver] → 交给 [DeploymentStats] 计数（含 XFF 启动自检）
 * - 每个响应：`X-Content-Type-Options` / `Referrer-Policy` / CSP / HTTPS 下的 HSTS；
 *   `/plugin-assets/` 下全部路径额外发送 `Access-Control-Allow-Origin` 为任意来源
 * - `Cache-Control` 在响应体就绪时按状态码决定：2xx / 304 按路径策略，其余（404 / 5xx 等）一律 `no-store`，
 *   避免 CDN 把"新版本发布瞬间的 404"当成 immutable 缓存一年
 */
internal class SecurityHeadersConfig {
    var resolver: ClientAddressResolver = ClientAddressResolver()
    var deploymentStats: DeploymentStats? = null
}

internal val SecurityHeaders = createApplicationPlugin("XkBotSecurityHeaders", ::SecurityHeadersConfig) {
    val resolver = pluginConfig.resolver
    val stats = pluginConfig.deploymentStats

    onCall { call ->
        val address = resolver.resolve(call)
        stats?.observe(address, hasForwardedFor = call.request.headers.contains("X-Forwarded-For"))
        val path = call.request.path()
        val headers = call.response.headers
        headers.append("X-Content-Type-Options", "nosniff")
        headers.append("Referrer-Policy", "same-origin")
        headers.append("Content-Security-Policy", ResponseHeaderPolicy.csp(path))
        if (address.https) headers.append("Strict-Transport-Security", ResponseHeaderPolicy.HSTS)
        if (path.startsWith("/plugin-assets/")) headers.append(HttpHeaders.AccessControlAllowOrigin, "*")
    }

    on(ResponseBodyReadyForSend) { call, content ->
        if (call.response.headers.contains(HttpHeaders.CacheControl)) return@on
        val status = content.status ?: call.response.status() ?: HttpStatusCode.OK
        val path = call.request.path()
        val value = if (status.value in 200..299 || status == HttpStatusCode.NotModified ||
            status == HttpStatusCode.SwitchingProtocols
        ) {
            ResponseHeaderPolicy.cacheControl(path)
        } else {
            ResponseHeaderPolicy.NO_STORE
        }
        call.response.headers.append(HttpHeaders.CacheControl, value)
    }
}

private val SAFE_METHODS = setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Options)

/**
 * 入口安全码拦截（API-CONTRACT §1.8，[EntryGate]）。未启用时零开销。
 *
 * - `GET/HEAD /<安全码>` → 下发入口 Cookie 并 302 到 `/`
 * - 带有效入口 Cookie → 放行
 * - 带 `Authorization: Bearer` → 放行（脚本按原方式调用，token 由路由校验）
 * - 其余一律 404 + 最小 HTML，不返回 SPA / 接口 JSON，看起来就是路径不存在
 *
 * 装在 [installRequestGuard] 之前：未解锁的请求连 Origin / 审计上下文都不进入。
 */
internal fun Application.installEntryGate(gate: EntryGate, resolver: ClientAddressResolver) {
    if (!gate.enabled) return
    intercept(ApplicationCallPipeline.Plugins) {
        val https = resolver.resolve(call).https
        val method = call.request.httpMethod
        if ((method == HttpMethod.Get || method == HttpMethod.Head) && gate.matchesPath(call.request.path())) {
            gate.issueCookie(call, https)
            call.response.headers.append(HttpHeaders.Location, "/")
            call.respond(HttpStatusCode.Found)
            finish()
            return@intercept
        }
        if (gate.matchesCookie(call.request.cookies[gate.nameFor(https)])) return@intercept
        if (call.request.headers[HttpHeaders.Authorization]?.startsWith("Bearer ", ignoreCase = true) == true) {
            return@intercept
        }
        if ((method == HttpMethod.Get || method == HttpMethod.Head) && isSandboxStaticPath(call.request.path())) {
            return@intercept
        }
        call.respondText(EntryGate.NOT_FOUND_HTML, ContentType.Text.Html, HttpStatusCode.NotFound)
        finish()
    }
}

/**
 * 入口闸门对沙箱 iframe 用到的公开静态资源放行（仅 GET/HEAD）。
 *
 * IFRAME 插件页跑在 `sandbox`（不含 `allow-same-origin`）里，origin 是 `null`：
 * - `import()` 动态导入 `/plugin-assets/` 下的文件是 CORS 请求，null origin 下 `credentials: same-origin` 不带 Cookie；
 * - `<script src="/plugin-frame.js">` 由不透明 origin 发起，浏览器按跨站处理，入口 Cookie 是 `SameSite=Lax`，
 *   子资源跨站请求不会携带。
 *
 * 两者都会被闸门挡成 404，插件页白屏。它们只是插件 jar 里的公开前端代码与宿主桥接脚本，
 * 不含任何数据；敏感数据一律经 postMessage 由宿主代发（宿主页本身仍受闸门保护）。
 * `/plugin-frame.html` 由父页面导航加载、能带 Cookie，**不**放行。
 */
internal fun isSandboxStaticPath(path: String): Boolean {
    if (path == "/plugin-frame.js") return true
    if (!path.startsWith("/plugin-assets/")) return false
    // 防御：带 `..` / 编码分隔符的路径一律不放行，避免借前缀绕过闸门
    val lower = path.lowercase()
    return ".." !in path && "%2e" !in lower && "%2f" !in lower && "%5c" !in lower && '\\' !in path
}

/**
 * Application 级拦截器（Plugins 阶段，早于路由处理）：
 *
 * 1. 预解析当前账号（不计失败，结果缓存，后续 `auth.verify` 不重复查库）
 * 2. Origin 校验（API-CONTRACT §1.2）：`/ws/` 下全部握手；Cookie 鉴权的非 GET/HEAD/OPTIONS `/api/` 请求。
 *    失败 403 `{"error":"Forbidden","message":"Origin 不匹配：期望 …，实际 …"}` + 审计 `auth.origin`（降噪）
 * 3. 用 [AuditActor] 把用户名放进协程上下文包住后续处理，审计 `actor` 自动取值
 */
internal fun Application.installRequestGuard(auth: TokenAuth, originPolicy: OriginPolicy) {
    intercept(ApplicationCallPipeline.Plugins) {
        val path = call.request.path()
        val isWs = path.startsWith("/ws/")
        val isApi = path.startsWith("/api/")
        if (!isWs && !isApi) return@intercept

        val account = auth.peekAccount(call)
        val needOriginCheck = isWs || (account != null && auth.isCookieAuth(call) && call.request.httpMethod !in SAFE_METHODS)
        if (needOriginCheck) {
            val origin = call.request.headers[HttpHeaders.Origin]
            val host = call.request.headers[HttpHeaders.Host]
            if (!originPolicy.isAllowed(origin, host)) {
                auth.reportOriginMismatch(call)
                call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Forbidden", "message" to originPolicy.mismatchMessage(origin, host)))
                finish()
                return@intercept
            }
        }
        if (account == null) return@intercept
        AuditActor.withActor(account.username) { proceed() }
    }
}
