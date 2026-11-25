package top.zoyn.xkbot.web.auth

import io.ktor.http.Headers
import io.ktor.server.application.ApplicationCall
import io.ktor.util.AttributeKey
import org.slf4j.LoggerFactory

/**
 * 一次请求解析出的客户端地址。
 *
 * @property ip 真实客户端 IP（不带端口）。对端不可信时就是 TCP 对端地址
 * @property https 用户到达本服务的链路是否为 HTTPS：对端可信时看 `X-Forwarded-Proto`，否则看连接本身是否 TLS
 * @property viaTrustedProxy TCP 对端是否在 `trusted-proxies` 内
 * @property missingRealIpHeader 对端可信，但真实 IP 头缺失 / 非法，已回退为对端地址
 */
public data class ClientAddress(
    val ip: String,
    val https: Boolean,
    val viaTrustedProxy: Boolean,
    val missingRealIpHeader: Boolean,
)

/**
 * 真实客户端地址解析（API-CONTRACT §1.3）。
 *
 * - TCP 对端不在 [trustedProxies] 内：`ip = 对端地址`，`https = 连接本身是否 TLS`，忽略全部转发头
 * - 对端可信：读 [clientIpHeader]
 *   - 值为 `X-Forwarded-For`（大小写不敏感）：合并所有同名头后从右往左跳过可信地址，取第一个不可信地址
 *   - 其他头：取首个值并 trim
 *   - 取到的值不是合法 IPv4 / IPv6 → 回退对端地址，`missingRealIpHeader = true`
 *   - `https = X-Forwarded-Proto 首值 == "https"`
 *
 * CIDR 匹配复用 [IpAllowList.contains]。实例无状态、线程安全。
 * 同一请求重复调用 [resolve] 会命中 [call] attributes 里的缓存。
 *
 * @param trustedProxies 可信代理的 IP 或 CIDR；为空 = 不采信任何转发头
 * @param clientIpHeader 承载真实客户端 IP 的头名，默认 `X-Real-IP`
 */
public class ClientAddressResolver internal constructor(
    trustedProxies: List<String>,
    clientIpHeader: String,
    /** 取 TCP 对端地址；仅测试替换（test host 的对端地址固定为 `localhost`）。 */
    private val peerAddressOf: (ApplicationCall) -> String,
) {
    public constructor(
        trustedProxies: List<String> = emptyList(),
        clientIpHeader: String = DEFAULT_CLIENT_IP_HEADER,
    ) : this(trustedProxies, clientIpHeader, { it.request.local.remoteAddress })

    public companion object {
        public const val DEFAULT_CLIENT_IP_HEADER: String = "X-Real-IP"
        private const val XFF = "X-Forwarded-For"
        private val CACHE_KEY: AttributeKey<ClientAddress> = AttributeKey("xkbot.web.client-address")
        private val logger = LoggerFactory.getLogger(ClientAddressResolver::class.java)
    }

    /** 规范化后的可信代理规则（只保留能解析的条目，供总览 / 诊断展示）。 */
    public val trustedProxies: List<String> = trustedProxies.map { it.trim() }.filter { it.isNotEmpty() }

    /** 实际使用的真实 IP 头名；空白配置回退为 `X-Real-IP`。 */
    public val clientIpHeader: String = clientIpHeader.trim().ifEmpty { DEFAULT_CLIENT_IP_HEADER }

    private val trusted: IpAllowList = IpAllowList.of(this.trustedProxies)
    private val useXff: Boolean = this.clientIpHeader.equals(XFF, ignoreCase = true)

    init {
        val invalid = this.trustedProxies.filterNot(IpAllowList::isValidRule)
        if (invalid.isNotEmpty()) {
            logger.warn("web-console.proxy.trusted-proxies 中以下条目无法解析，已忽略: {}", invalid)
        }
    }

    /** 是否配置了任何可信代理。 */
    public val hasTrustedProxies: Boolean get() = !trusted.allowAll

    /** [ip] 是否属于可信代理。 */
    public fun isTrustedProxy(ip: String): Boolean = trusted.contains(ip)

    /** 解析当前请求的客户端地址；结果缓存在 call attributes 上。 */
    public fun resolve(call: ApplicationCall): ClientAddress {
        call.attributes.getOrNull(CACHE_KEY)?.let { return it }
        // 连接本身是否 TLS：只看 local（不安装 ForwardedHeaders 插件，转发头由本类按可信规则处理）
        val scheme = call.request.local.scheme
        val tls = scheme.equals("https", ignoreCase = true) || scheme.equals("wss", ignoreCase = true)
        val resolved = resolve(peerAddressOf(call), call.request.headers, tls)
        call.attributes.put(CACHE_KEY, resolved)
        return resolved
    }

    /**
     * 纯函数版本，便于单元测试。
     *
     * @param remoteAddress TCP 对端地址（可带端口，如 `1.2.3.4:5678` / `[::1]:5678`）
     * @param headers 请求头
     * @param connectionIsTls 连接本身是否 TLS
     */
    public fun resolve(remoteAddress: String, headers: Headers, connectionIsTls: Boolean): ClientAddress {
        val peer = stripPort(remoteAddress)
        if (!isTrustedProxy(peer)) {
            return ClientAddress(ip = peer, https = connectionIsTls, viaTrustedProxy = false, missingRealIpHeader = false)
        }
        val https = headers["X-Forwarded-Proto"]
            ?.substringBefore(',')
            ?.trim()
            .equals("https", ignoreCase = true)
        val candidate = if (useXff) pickFromXff(headers) else headers[clientIpHeader]?.trim()
        val realIp = candidate?.takeIf { it.isNotEmpty() && IpAllowList.isValidIp(it) }?.let(::normalizeIp)
        return if (realIp == null) {
            ClientAddress(ip = peer, https = https, viaTrustedProxy = true, missingRealIpHeader = true)
        } else {
            ClientAddress(ip = realIp, https = https, viaTrustedProxy = true, missingRealIpHeader = false)
        }
    }

    /**
     * 从右往左跳过可信地址，返回第一个不可信条目（可能是非法值，由调用方判定）。
     * 全部条目都可信时返回最左端条目；头缺失返回 null。
     */
    private fun pickFromXff(headers: Headers): String? {
        val entries = headers.getAll(XFF).orEmpty()
            .flatMap { it.split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (entries.isEmpty()) return null
        for (i in entries.indices.reversed()) {
            val e = entries[i]
            // 非法值不能当可信地址跳过：直接返回让上层回退到对端地址
            if (!IpAllowList.isValidIp(e)) return e
            if (!isTrustedProxy(e)) return e
        }
        return entries.first()
    }

    /** 去掉方括号（`[::1]` → `::1`），其余保持原样。 */
    private fun normalizeIp(ip: String): String =
        if (ip.startsWith("[") && ip.endsWith("]")) ip.substring(1, ip.length - 1) else ip
}
