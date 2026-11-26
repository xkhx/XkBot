package top.zoyn.xkbot.web.service

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.web.auth.ClientAddress
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 部署安全统计，供总览（`GET /api/overview` 的 `security` 段）读取。
 *
 * - [plainHttp24h]：最近 24 小时内解析结果 `https=false` 且来源 IP 不是回环地址的请求数
 *   （说明有人在公网走明文 HTTP 访问控制台）
 * - [missingRealIp24h]：最近 24 小时内对端是可信代理、但真实 IP 头缺失 / 非法的请求数
 *   （说明反向代理没有正确传 `X-Real-IP` 等头，限流 / 审计会全部落到代理地址上）
 * - [defaultToken]：`web-console.admin-token` 是否仍为默认值 `change-me`
 *
 * 计数采用 24 小时滑动窗口：按分钟分桶（1440 桶环形数组），读取时汇总未过期的桶。
 * 由 Web 控制台对每个请求调用 [observe]；线程安全。
 *
 * @param defaultToken admin-token 是否仍为 `change-me`
 * @param trustedProxiesConfigured 是否配置了可信代理；为 false 时收到带 `X-Forwarded-For`
 *  的请求会打一次 warn（启动自检）
 * @param publicUrlConfigured 是否配置了 `web-console.public-url`；为 false 时收到带
 *  `X-Forwarded-For` 的请求会打一次 warn，并在总览提示（见 [proxiedWithoutPublicUrl]）
 * @param clock 毫秒时钟，测试可注入
 */
public class DeploymentStats(
    public val defaultToken: Boolean = false,
    private val trustedProxiesConfigured: Boolean = false,
    private val publicUrlConfigured: Boolean = false,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val logger = LoggerFactory.getLogger(DeploymentStats::class.java)
    private val plainHttp = SlidingCounter(clock)
    private val missingRealIp = SlidingCounter(clock)
    private val xffWarned = AtomicBoolean(false)
    private val publicUrlWarned = AtomicBoolean(false)

    /**
     * 是否见过带 `X-Forwarded-For` 的请求、而 `web-console.public-url` 为空。
     * 此时 Origin 校验退回与 `Host` 头比对，反代不透传 Host 会导致写操作 / WebSocket 全部 403。
     */
    public val proxiedWithoutPublicUrl: Boolean get() = publicUrlWarned.get()

    /** 最近 24 小时明文 HTTP（非回环来源）请求数。 */
    public val plainHttp24h: Long get() = plainHttp.sum()

    /** 最近 24 小时可信代理缺少 / 传了非法真实 IP 头的请求数。 */
    public val missingRealIp24h: Long get() = missingRealIp.sum()

    /** 一次性读取全部指标。 */
    public fun snapshot(): Snapshot = Snapshot(
        plainHttp24h = plainHttp24h,
        missingRealIp24h = missingRealIp24h,
        defaultToken = defaultToken,
        proxiedWithoutPublicUrl = proxiedWithoutPublicUrl,
    )

    /**
     * 记录一次请求。
     *
     * @param address 该请求的 [ClientAddress] 解析结果
     * @param hasForwardedFor 请求是否带 `X-Forwarded-For` 头（用于启动自检）
     */
    public fun observe(address: ClientAddress, hasForwardedFor: Boolean = false) {
        if (!address.https && !isLoopback(address.ip)) plainHttp.increment()
        if (address.viaTrustedProxy && address.missingRealIpHeader) missingRealIp.increment()
        if (hasForwardedFor && !trustedProxiesConfigured && xffWarned.compareAndSet(false, true)) {
            logger.warn(
                "Web 控制台收到带 X-Forwarded-For 的请求（来源 {}），但 web-console.proxy.trusted-proxies 为空：" +
                    "控制台可能部署在反向代理后，所有来源都会被识别为代理地址（限流 / 封禁 / 审计会互相影响）。" +
                    "请在 trusted-proxies 中填写反向代理地址（同机部署填 [\"127.0.0.1\", \"::1\"]）",
                address.ip,
            )
        }
        if (hasForwardedFor && !publicUrlConfigured && publicUrlWarned.compareAndSet(false, true)) {
            logger.warn(
                "Web 控制台收到带 X-Forwarded-For 的请求（来源 {}），但 web-console.public-url 为空：" +
                    "Origin 校验将与请求的 Host 头比对，反向代理未透传 Host 时写操作与 WebSocket 会全部 403。" +
                    "请配置 web-console.public-url（如 https://bot.example.com），或在反代中设置 proxy_set_header Host \$host",
                address.ip,
            )
        }
    }

    @kotlinx.serialization.Serializable
    public data class Snapshot(
        val plainHttp24h: Long,
        val missingRealIp24h: Long,
        val defaultToken: Boolean,
        val proxiedWithoutPublicUrl: Boolean = false,
    )

    /** 按分钟分桶的 24 小时滑动计数器。 */
    private class SlidingCounter(private val clock: () -> Long) {
        private val buckets = LongArray(BUCKETS)
        private val stamps = LongArray(BUCKETS) { -1L }

        @Synchronized
        fun increment() {
            val minute = clock() / 60_000L
            val idx = (minute % BUCKETS).toInt()
            if (stamps[idx] != minute) {
                stamps[idx] = minute
                buckets[idx] = 0
            }
            buckets[idx]++
        }

        @Synchronized
        fun sum(): Long {
            val minute = clock() / 60_000L
            var total = 0L
            for (i in 0 until BUCKETS) {
                val stamp = stamps[i]
                if (stamp >= 0 && minute - stamp < BUCKETS) total += buckets[i]
            }
            return total
        }

        companion object {
            const val BUCKETS = 24 * 60
        }
    }

    private fun isLoopback(ip: String): Boolean {
        val s = ip.trim().removePrefix("[").substringBefore("]").substringBefore("%")
        return s.startsWith("127.") || s == "::1" || s == "0:0:0:0:0:0:0:1" ||
            s.startsWith("::ffff:127.", ignoreCase = true) || s == "localhost"
    }
}
