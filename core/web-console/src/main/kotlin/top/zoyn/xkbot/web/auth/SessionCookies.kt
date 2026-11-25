package top.zoyn.xkbot.web.auth

import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall

/**
 * 会话 Cookie（API-CONTRACT §1.1）。
 *
 * - 经 HTTPS 访问（[ClientAddress.https]）：`__Host-xk_session=<token>; Max-Age=..; Path=/; Secure; HttpOnly; SameSite=Strict`
 * - 本机 HTTP：`xk_session=<token>; Max-Age=..; Path=/; HttpOnly; SameSite=Strict`
 *
 * 直接写 `Set-Cookie` 头而不用 `call.response.cookies.append`：后者在连接本身不是 TLS 时拒绝写
 * `Secure` Cookie，而 TLS 在反向代理上终止，Ktor 看到的永远是明文连接。
 *
 * token 是 64 位十六进制串，无需编码。
 */
public object SessionCookies {
    public const val SECURE_NAME: String = "__Host-xk_session"
    public const val PLAIN_NAME: String = "xk_session"

    /** 鉴权读取顺序（Bearer 之后）。 */
    public val READ_ORDER: List<String> = listOf(SECURE_NAME, PLAIN_NAME)

    /** 按 HTTPS 判断取 Cookie 名。 */
    public fun nameFor(https: Boolean): String = if (https) SECURE_NAME else PLAIN_NAME

    /** 登录成功下发会话 Cookie。 */
    public fun issue(call: ApplicationCall, token: String, https: Boolean, maxAgeSeconds: Long) {
        call.response.headers.append(HttpHeaders.SetCookie, render(nameFor(https), token, https, maxAgeSeconds), safeOnly = false)
    }

    /**
     * 登出：对当前访问方式对应的 Cookie 名，以及请求里实际带上的会话 Cookie，都下发 `Max-Age=0`。
     * `__Host-` 前缀的 Cookie 删除时也必须带 `Secure`，否则浏览器不认。
     */
    public fun clear(call: ApplicationCall, https: Boolean) {
        val names = buildSet {
            add(nameFor(https))
            READ_ORDER.filterTo(this) { call.request.cookies.rawCookies.containsKey(it) }
        }
        for (name in names) {
            call.response.headers.append(
                HttpHeaders.SetCookie,
                render(name, "", secure = name == SECURE_NAME || https, maxAgeSeconds = 0),
                safeOnly = false,
            )
        }
    }

    internal fun render(name: String, value: String, secure: Boolean, maxAgeSeconds: Long): String = buildString {
        append(name).append('=').append(value)
        append("; Max-Age=").append(maxAgeSeconds.coerceAtLeast(0))
        if (maxAgeSeconds <= 0) append("; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
        append("; Path=/")
        if (secure) append("; Secure")
        append("; HttpOnly; SameSite=Strict")
    }
}
