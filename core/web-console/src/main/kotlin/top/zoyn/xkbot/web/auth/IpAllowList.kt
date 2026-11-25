package top.zoyn.xkbot.web.auth

/**
 * IP 白名单匹配：支持精确 IP 与 CIDR 网段（IPv4 / IPv6）。
 *
 * 用途：Web 控制台暴露公网时，只放行白名单内的来源 IP，其余直接 403，连鉴权路径都不进，
 * 把扫描器 / 爆破挡在最外层。
 *
 * 规则格式（每条独立）：
 * - 精确 IPv4：`203.0.113.5`
 * - IPv4 CIDR：`203.0.113.0/24`、`10.0.0.0/8`
 * - 精确 IPv6：`2001:db8::1`
 * - IPv6 CIDR：`2001:db8::/32`
 *
 * 解析失败的规则会被跳过（构造时静默忽略，避免一条笔误导致整个白名单失效）。
 *
 * [allowAll] 为 true（白名单为空）时 [isAllowed] 永远返回 true，即"不启用白名单"。
 */
public class IpAllowList private constructor(
    private val rules: List<Rule>,
) {
    /** 白名单为空 = 不限制，放行所有。 */
    public val allowAll: Boolean get() = rules.isEmpty()

    public fun isAllowed(ip: String): Boolean {
        if (rules.isEmpty()) return true
        return contains(ip)
    }

    /**
     * 严格匹配：[ip] 命中任一规则才返回 true；规则为空时返回 **false**（与 [isAllowed] 的
     * "空=放行所有"语义相反）。供可信代理判断等"空=不信任任何人"的场景复用 CIDR 匹配。
     */
    public fun contains(ip: String): Boolean {
        if (rules.isEmpty()) return false
        val addr = parseIp(ip) ?: return false
        return rules.any { it.matches(addr) }
    }

    public companion object {
        public fun of(entries: List<String>): IpAllowList {
            val rules = entries.mapNotNull { parseRule(it.trim()) }
            return IpAllowList(rules)
        }

        /**
         * 校验一条规则字符串是否合法（精确 IP 或 CIDR 网段，IPv4/IPv6）。
         * 给命令 / API 在写入白名单前做输入校验用，避免存入无法解析的脏数据。
         */
        public fun isValidRule(entry: String): Boolean = parseRule(entry.trim()) != null

        private fun parseRule(entry: String): Rule? {
            if (entry.isEmpty()) return null
            val slash = entry.indexOf('/')
            return if (slash < 0) {
                val addr = parseIp(entry) ?: return null
                Rule(addr, addr.size * 8) // 精确匹配 = 全位前缀
            } else {
                val addr = parseIp(entry.substring(0, slash)) ?: return null
                val prefix = entry.substring(slash + 1).toIntOrNull() ?: return null
                if (prefix < 0 || prefix > addr.size * 8) return null
                Rule(addr, prefix)
            }
        }

        /**
         * 把 IP 字符串解析为字节数组（IPv4=4 字节，IPv6=16 字节）。
         * 用 [java.net.InetAddress] 但**不做 DNS 解析**（仅纯数字 IP 才走到这里）。
         */
        internal fun parseIp(ip: String): ByteArray? {
            val cleaned = stripZoneAndBrackets(ip)
            // 仅接受纯数字 IP，避免 InetAddress 触发 DNS 查询
            if (!looksNumericIp(cleaned)) return null
            // IPv4 必须是严格的四段点分十进制（每段 0-255）。否则像 999.1.1.1 这种
            // 非法字面量会被 InetAddress 当成主机名去做 DNS 解析（转发头可被伪造，不能放任）
            if (!cleaned.contains(':') && !isStrictIpv4(cleaned)) return null
            return runCatching { java.net.InetAddress.getByName(cleaned).address }.getOrNull()
        }

        /** 是否为合法的纯数字 IPv4 / IPv6 字面量（可带方括号；不接受 zone id 之外的任何修饰）。 */
        public fun isValidIp(ip: String): Boolean = parseIp(ip) != null

        private fun isStrictIpv4(s: String): Boolean {
            val parts = s.split('.')
            if (parts.size != 4) return false
            return parts.all { p ->
                p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } && p.toInt() <= 255
            }
        }

        private fun stripZoneAndBrackets(ip: String): String {
            var s = ip.trim()
            if (s.startsWith("[")) s = s.removePrefix("[").substringBefore("]")
            // 去掉 IPv6 zone id（如 fe80::1%eth0）
            val pct = s.indexOf('%')
            if (pct >= 0) s = s.substring(0, pct)
            return s
        }

        private fun looksNumericIp(s: String): Boolean {
            if (s.isEmpty()) return false
            // IPv4：仅数字和点；IPv6：仅十六进制、冒号
            val isV4 = s.all { it.isDigit() || it == '.' } && s.contains('.')
            // IPv6 允许内嵌 IPv4 尾部（如 ::ffff:192.0.2.1）
            val isV6 = s.all { it.isDigit() || (it in 'a'..'f') || (it in 'A'..'F') || it == ':' || it == '.' } &&
                s.contains(':')
            return isV4 || isV6
        }
    }

    private class Rule(private val network: ByteArray, private val prefixBits: Int) {
        fun matches(addr: ByteArray): Boolean {
            // 不同协议族（v4 vs v6）不匹配
            if (addr.size != network.size) return false
            var bitsLeft = prefixBits
            var i = 0
            while (bitsLeft >= 8 && i < addr.size) {
                if (addr[i] != network[i]) return false
                bitsLeft -= 8
                i++
            }
            if (bitsLeft == 0) return true
            // 最后不足 8 位的部分按掩码比较
            val mask = (0xFF shl (8 - bitsLeft)) and 0xFF
            return (addr[i].toInt() and mask) == (network[i].toInt() and mask)
        }
    }
}
