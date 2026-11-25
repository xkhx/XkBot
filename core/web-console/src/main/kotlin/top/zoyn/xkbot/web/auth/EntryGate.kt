package top.zoyn.xkbot.web.auth

import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import java.security.MessageDigest
import java.util.HexFormat

/**
 * 入口安全码（API-CONTRACT §1.8）。
 *
 * 配置 `web-console.entry-code` 非空时启用：浏览器第一次访问 `/<安全码>` 解锁，服务端下发
 * 入口 Cookie；之后带着这个 Cookie 的请求正常放行，没有的一律 404（页面、静态资源、接口、
 * WebSocket 都一样），对外看起来就是路径不存在。
 *
 * 设计取舍：
 * - **用 Cookie 而不是把控制台挂到 `/<安全码>/` 子路径**：SPA 不需要配 `base`、换安全码不用
 *   重新构建，静态资源 / 接口 / WebSocket 自动带上 Cookie。
 * - **Cookie 里不放明文安全码**，存 `SHA-256("xkbot-entry:" + code)`，比对用常量时间比较。
 * - **SameSite=Lax 而不是 Strict**：从外站链接点进来时 Strict 不发送 Cookie，会把正常用户
 *   404 掉；Lax 在顶层导航时会带上。
 * - **不做 loopback 豁免**：本机反向代理没配 `trusted-proxies` 时解析出的客户端 IP 就是
 *   127.0.0.1，豁免等于直接绕过。
 * - 安全码限制为 `[A-Za-z0-9_-]{4,64}`（URL 里不用转义）。填了非法值时 [invalid] 为 true，
 *   调用方应按「未启用」处理并在启动日志报错，避免把人锁在外面。
 */
public class EntryGate(entryCode: String = "") {

    public companion object {
        public const val SECURE_COOKIE_NAME: String = "__Host-xk_entry"
        public const val PLAIN_COOKIE_NAME: String = "xk_entry"

        /** 入口 Cookie 有效期：180 天。过期后重新访问 `/<安全码>` 即可。 */
        public const val DEFAULT_MAX_AGE_SECONDS: Long = 180L * 24 * 60 * 60

        /** 合法安全码：4–64 位字母 / 数字 / `_` / `-`。 */
        public val CODE_REGEX: Regex = Regex("[A-Za-z0-9_-]{4,64}")

        private const val HASH_PREFIX: String = "xkbot-entry:"

        /** 未解锁时的 404 页面：尽量像普通 404，不暴露控制台的存在。 */
        public const val NOT_FOUND_HTML: String =
            "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">" +
                "<title>404 Not Found</title></head><body><h1>Not Found</h1>" +
                "<p>The requested URL was not found on this server.</p></body></html>"
    }

    private val raw: String = entryCode.trim()

    /** 生效的安全码；配置为空或非法时为 null。 */
    public val code: String? = raw.takeIf { it.isNotEmpty() && CODE_REGEX.matches(it) }

    /** 是否启用入口安全码。 */
    public val enabled: Boolean get() = code != null

    /** 配置了安全码但不合法（调用方应告警并按未启用处理）。 */
    public val invalid: Boolean get() = raw.isNotEmpty() && code == null

    private val token: String? = code?.let { sha256Hex(HASH_PREFIX + it) }

    /** [path] 是否正好是解锁地址 `/<安全码>`（允许末尾多一个 `/`）。 */
    public fun matchesPath(path: String): Boolean {
        val c = code ?: return false
        return path.trimEnd('/') == "/$c"
    }

    /** 按访问方式取 Cookie 名：HTTPS 下 `__Host-xk_entry`，本机 HTTP 下 `xk_entry`。 */
    public fun nameFor(https: Boolean): String = if (https) SECURE_COOKIE_NAME else PLAIN_COOKIE_NAME

    /** 请求携带的 Cookie 值是否有效。 */
    public fun matchesCookie(value: String?): Boolean {
        val expected = token ?: return false
        val v = value?.trim()
        if (v.isNullOrEmpty()) return false
        return MessageDigest.isEqual(v.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))
    }

    /**
     * 解锁成功：下发入口 Cookie。直接写 `Set-Cookie` 头（同 [SessionCookies]），
     * 因为 TLS 在反向代理上终止，[https] 由可信代理头决定。
     */
    public fun issueCookie(call: ApplicationCall, https: Boolean) {
        val value = token ?: return
        val name = nameFor(https)
        call.response.headers.append(
            HttpHeaders.SetCookie,
            buildString {
                append(name).append('=').append(value)
                append("; Max-Age=").append(DEFAULT_MAX_AGE_SECONDS)
                append("; Path=/")
                if (https || name == SECURE_COOKIE_NAME) append("; Secure")
                append("; HttpOnly; SameSite=Lax")
            },
            safeOnly = false,
        )
    }

    private fun sha256Hex(text: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))
}
