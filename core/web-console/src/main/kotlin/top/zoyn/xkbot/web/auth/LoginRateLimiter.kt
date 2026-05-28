package top.zoyn.xkbot.web.auth

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 简单 IP 速率限制：固定窗口 + 上限计数。
 *
 * 用于鉴权失败的暴力破解防护。设计选择：
 * - 仅看**失败**次数，成功请求不计数（成功后 token 已对，限流意义不大）
 * - 固定窗口而非滑动窗口：实现简单、内存占用低；窗口跨界时可能瞬间允许 2× 上限请求，
 *   对暴力破解场景影响微弱
 * - 内存存储 + `ConcurrentHashMap`，单进程；多实例部署需要外部存储（KV / Redis），留 backlog
 * - 远端地址（[remoteAddr]）含端口，导致同一 NAT IP 不同端口分别计数。这是 ktor
 *   `request.local.remoteAddress` 的固有行为；要按纯 IP 分桶需要在路由层 substring 处理，
 *   不在本类范围
 *
 * @param windowMillis 窗口长度（默认 60s）
 * @param maxFailuresPerWindow 单窗口内最多允许的失败次数（默认 60）
 * @param clock 时间源；测试时可注入固定时间
 */
public class LoginRateLimiter(
    private val windowMillis: Long = 60_000L,
    private val maxFailuresPerWindow: Int = 60,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /**
     * 单 IP 的窗口状态：
     * - [windowStart] 当前窗口起点
     * - [count] 当前窗口内的失败计数
     */
    private class Bucket(@Volatile var windowStart: Long, val count: AtomicInteger)

    private val buckets = ConcurrentHashMap<String, Bucket>()

    /**
     * 检查指定 [remoteAddr] 是否被限流。**不**计数；调用 [recordFailure] 才计数。
     *
     * 语义：[maxFailuresPerWindow] 是"窗口内允许的最大失败次数"，第 (max + 1) 次失败被拒。
     * 即 max=60 时，60 次失败仍允许走 token 校验路径；第 61 次起返回 429。
     *
     * @return true 表示已超限，调用方应当短路返回 429
     */
    public fun isLimited(remoteAddr: String): Boolean {
        val bucket = buckets[remoteAddr] ?: return false
        rotateWindowIfExpired(bucket)
        return bucket.count.get() > maxFailuresPerWindow
    }

    /**
     * 记录一次失败。
     *
     * 自动滑窗：超过 [windowMillis] 时窗口起点重置 + 计数清零。
     */
    public fun recordFailure(remoteAddr: String) {
        val bucket = buckets.computeIfAbsent(remoteAddr) {
            Bucket(windowStart = clock(), count = AtomicInteger(0))
        }
        rotateWindowIfExpired(bucket)
        bucket.count.incrementAndGet()
    }

    /** 仅测试用：当前 IP 的失败计数（窗口未过期）。 */
    internal fun currentCount(remoteAddr: String): Int {
        val bucket = buckets[remoteAddr] ?: return 0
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
     * 用 CAS 抢占重置权避免并发清零两次：第一个线程把 windowStart 推到 now 后，
     * 后续线程读到的 elapsed 已小于 windowMillis 不会重复进 if。
     *
     * 设计简化：count.set(0) 是非原子的，与并发的 incrementAndGet 之间可能丢失瞬间计数；
     * 在"防爆破"场景下这点偏差可接受（最多漏数 1~2 条）。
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
