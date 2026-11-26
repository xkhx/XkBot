package top.zoyn.xkbot.web.auth

import org.slf4j.LoggerFactory
import java.net.URI

/**
 * Origin 校验规则（API-CONTRACT §1.2）。
 *
 * - 配置了 `web-console.public-url`：`Origin` 必须等于其 scheme + host + port
 *   （大小写不敏感，默认端口 80 / 443 可省略）
 * - 未配置：`Origin` 的 host[:port] 必须等于请求 `Host` 头
 * - 缺少 `Origin` 头、或值为 `null`（无源 iframe / file://）→ 不通过
 *
 * 何时校验由调用方决定：Cookie 鉴权的 `/api/` 写请求、`/ws/` 下全部握手。
 */
public class OriginPolicy(publicUrl: String = "") {
    private val logger = LoggerFactory.getLogger(OriginPolicy::class.java)

    /** 规范化后的期望 Origin（`https://bot.example.com`）；未配置或无法解析为 null。 */
    public val expectedOrigin: String? = publicUrl.trim().takeIf { it.isNotEmpty() }?.let { raw ->
        normalizeOrigin(raw) ?: run {
            logger.warn("web-console.public-url = \"{}\" 无法解析为 scheme://host[:port]，Origin 校验改为与 Host 头比对", raw)
            null
        }
    }

    /** [origin] 是否允许；[host] 为请求的 `Host` 头。 */
    public fun isAllowed(origin: String?, host: String?): Boolean {
        val o = origin?.trim()
        if (o.isNullOrEmpty() || o.equals("null", ignoreCase = true)) return false
        val normalized = normalizeOrigin(o) ?: return false
        expectedOrigin?.let { return normalized == it }
        val h = host?.trim()?.lowercase()
        if (h.isNullOrEmpty()) return false
        val originHostPort = normalized.substringAfter("://")
        return originHostPort == h || originHostPort == stripDefaultPort(h, normalized.substringBefore("://"))
    }

    /**
     * 校验失败时给前端的说明：「Origin 不匹配：期望 X，实际 Y」。
     *
     * 只回显配置的 `public-url`（规范化后）和请求自己带来的 `Origin` / `Host`，不泄露其他信息；
     * 实际值截断到 [MAX_ECHO] 个字符，避免把超长头原样回显。
     */
    public fun mismatchMessage(origin: String?, host: String?): String {
        val o = origin?.trim()
        val actual = when {
            o.isNullOrEmpty() -> "（缺少 Origin 头）"
            o.equals("null", ignoreCase = true) -> "null"
            else -> (normalizeOrigin(o) ?: o).take(MAX_ECHO)
        }
        val expected = expectedOrigin ?: run {
            val h = host?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.take(MAX_ECHO)
            val scheme = o?.let { normalizeOrigin(it) }?.substringBefore("://") ?: "http(s)"
            if (h == null) "（缺少 Host 头）" else "$scheme://$h"
        }
        val hint = if (expectedOrigin == null) "（未配置 web-console.public-url，按 Host 头比对）" else ""
        return "Origin 不匹配：期望 $expected，实际 $actual$hint"
    }

    public companion object {
        private const val MAX_ECHO = 200

        /** `scheme://host[:port]`（小写，去掉默认端口和路径）；非法返回 null。 */
        internal fun normalizeOrigin(raw: String): String? {
            val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase() ?: return null
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.lowercase() ?: return null
            val port = uri.port
            val defaultPort = if (scheme == "https") 443 else 80
            return if (port == -1 || port == defaultPort) "$scheme://$host" else "$scheme://$host:$port"
        }

        private fun stripDefaultPort(hostHeader: String, scheme: String): String {
            val suffix = if (scheme == "https") ":443" else ":80"
            return if (hostHeader.endsWith(suffix)) hostHeader.removeSuffix(suffix) else hostHeader
        }
    }
}
