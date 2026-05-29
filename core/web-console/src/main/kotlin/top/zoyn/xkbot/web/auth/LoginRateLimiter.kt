package top.zoyn.xkbot.web.auth

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * IP 速率限制 + 累计封禁：固定窗口计数 + 超阈值后整段封禁。
 *
 * 用于鉴权失败的暴力破解 / 端口扫描防护。设计选择：
 * - 仅看**失败**次数，成功请求不计数（成功后 token 已对，限流意义不大）
 * - 固定窗口而非滑动窗口：实现简单、内存占用低；窗口跨界时可能瞬间允许 2× 上限请求，
 *   对暴力破解场景影响微弱
 * - 内存存储 + `ConcurrentHashMap`，单进程；多实例部署需要外部存储（KV / Redis），留 backlog
 * - **调用方负责把 [remoteAddr] 归一为纯 IP**（剥掉端口），否则同一 NAT IP 不同端口分别
 *   计数会让攻击者换端口绕过。见 [TokenAuth] 的 `clientIp`
 *
 * 两级防护：
 * 1. 窗口内失败 > [maxFailuresPerWindow] → 临时 429（窗口过了自动恢复）
 * 2. 失败累计 >= [banThreshold] → 封禁 [banDurationMillis]，封禁期内一律拒绝
 *
 * @param windowMillis 滑动计数窗口长度（默认 60s）
 * @param maxFailuresPerWindow 单窗口内最多允许的失败次数（默认 20）
 * @param banThreshold 触发封禁的累计失败阈值（默认 30）；<=0 表示不启用封禁
 * @param banDurationMillis 封禁时长（默认 30 分钟）
 * @param clock 时间源；测试时可注入固定时间
 */
public class LoginRateLimiter(
    private val windowMillis: Long = 60_000L,
    private val maxFailuresPerWindow: Int = 20,
    private val banThreshold: Int = 30,
    private val banDurationMillis: Long = 30 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /**
     * 单 IP 的状态：
     * - [windowStart] 当前窗口起点
     * - [count] 当前窗口内的失败计数
     * - [bannedUntil] 封禁截止时间戳（0 表示未封禁）
     */
    private class Bucket(
        @Volatile var windowStart: Long,
        val count: AtomicInteger,
        @Volatile var bannedUntil: Long = 0L,
    )

    private val buckets = ConcurrentHashMap<String, Bucket>()

    /**
     * 检查指定 [ip] 是否被限流 / 封禁。**不**计数。
     *
     * @return true 表示应当短路返回 429（窗口超限或处于封禁期）
     */
    public fun isLimited(ip: String): Boolean {
        val bucket = buckets[ip] ?: return false
        val now = clock()
        if (bucket.bannedUntil > now) return true
        rotateWindowIfExpired(bucket)
        return bucket.count.get() > maxFailuresPerWindow
    }

    /**
     * 记录一次失败，必要时升级为封禁。
     *
     * @return true 表示**本次失败刚好触发了封禁**（首次跨过 [banThreshold]），
     *   调用方可据此打一条显著的安全告警日志；false 表示常规计数
     */
    public fun recordFailure(ip: String): Boolean {
        val bucket = buckets.computeIfAbsent(ip) {
            Bucket(windowStart = clock(), count = AtomicInteger(0))
        }
        val now = clock()
        // 已在封禁期：续不续期都行，这里不延长（避免封禁无限叠加），直接返回 false
        if (bucket.bannedUntil > now) return false
        rotateWindowIfExpired(bucket)
        val newCount = bucket.count.incrementAndGet()
        if (banThreshold > 0 && newCount >= banThreshold && bucket.bannedUntil <= now) {
            bucket.bannedUntil = now + banDurationMillis
            return true
        }
        return false
    }

    /** 指定 IP 当前是否处于封禁期。 */
    public fun isBanned(ip: String): Boolean {
        val bucket = buckets[ip] ?: return false
        return bucket.bannedUntil > clock()
    }

    /** 仅测试用：当前 IP 的失败计数（窗口未过期）。 */
    internal fun currentCount(ip: String): Int {
        val bucket = buckets[ip] ?: return 0
        rotateWindowIfExpired(bucket)
        return bucket.count.get()
    }

    /** 仅测试用：清空所有 bucket。 */
    internal fun reset() {
        buckets.clear()
    }

    /**
     * 当 bucket 窗口已过期时，原地重置起点 + 计数清零。
     *
     * 封禁状态独立于计数窗口：窗口重置不解封，靠 [Bucket.bannedUntil] 到点自然失效。
     */
    private fun rotateWindowIfExpired(bucket: Bucket) {
        val now = clock()
        val elapsed = now - bucket.windowStart
        if (elapsed >= windowMillis) {
            bucket.windowStart = now
            bucket.count.set(0)
        }
    }
}
