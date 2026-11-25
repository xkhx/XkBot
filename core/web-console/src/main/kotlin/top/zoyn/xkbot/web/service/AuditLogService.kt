package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicLong

/**
 * 单条操作审计记录的 DTO。
 *
 * @property id 进程内单调递增 id（重启后重置），给前端做 React key + 排序
 * @property timeMs 事件时间 epochMillis
 * @property source 操作来源：`web` / `console` / `system`
 * @property type 操作类型，分层命名：`plugin.load` / `bot.reconnect` / `command.exec` / `auth.fail`
 * @property target 操作目标的稳定标识：插件 id / sessionLabel / 命令 payload 截断 / IP 等
 * @property ok 业务结果是否成功
 * @property message 人类可读细节，可空
 * @property actor 执行者：Web 写操作为 Web 账号用户名；控制台命令为 `"console"`；系统事件为 null
 */
@Serializable
public data class AuditEntry(
    val id: Long,
    val timeMs: Long,
    val source: String,
    val type: String,
    val target: String,
    val ok: Boolean,
    val message: String = "",
    val actor: String? = null,
)

/**
 * 操作审计日志（内存环形缓冲 + 可选持久化）。
 *
 * **范围**：仅记录写操作类的"执行结果"事件，**不**记录每条 API 读取（避免刷屏）。
 *
 * **存储**：
 * - 内存：进程内环形 [java.util.ArrayDeque]，固定容量 [capacity]；超过后丢弃最旧。
 *   服务于"实时审计面板"，重启清空
 * - 持久化：可选注入 [persistence]，命中 [AuditPersistence.isSecurityEvent] 的关键安全事件
 *   会异步落盘（`auth.*` / `account.login*` / `account.password*` / `web.ip.*` 等），
 *   重启不丢，可事后追溯。普通事件（plugin.reload 等）只进内存
 *
 * **线程安全**：所有访问通过 [lock] 串行；并发写不会丢条目，但顺序保证仅在单进程内。
 */
public class AuditLogService(
    public val capacity: Int = 1000,
    private val persistence: AuditPersistence? = null,
    /** 非 null 时每条审计都会以 `audit.appended` 发布到事件通道。 */
    private val eventHub: top.zoyn.xkbot.web.event.EventHub? = null,
) {
    private val logger = LoggerFactory.getLogger(AuditLogService::class.java)
    private val lock = Any()
    private val buffer = ArrayDeque<AuditEntry>(capacity)
    private val seq = AtomicLong()
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(AuditEntry) -> Unit>()

    /**
     * 注册审计监听器（每条新审计同步回调一次，如总览的安全事件统计）。监听器抛错只打 warn。
     * 返回的句柄 close 后移除。
     */
    public fun addListener(listener: (AuditEntry) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    /**
     * 记录一条审计。
     *
     * 不抛异常：内部失败仅打 warn，避免业务路径被审计层拖死。
     *
     * @param actor 执行者；为 null 时读取 [AuditActor.current]（Web 请求拦截器 / 控制台命令路径已设置）
     */
    public fun record(
        source: String,
        type: String,
        target: String,
        ok: Boolean,
        message: String = "",
        actor: String? = null,
    ) {
        try {
            val entry = AuditEntry(
                id = seq.incrementAndGet(),
                timeMs = System.currentTimeMillis(),
                source = source,
                type = type,
                target = target,
                ok = ok,
                message = message,
                actor = actor ?: AuditActor.current(),
            )
            synchronized(lock) {
                if (buffer.size >= capacity) buffer.removeFirst()
                buffer.addLast(entry)
            }
            // 关键安全事件落盘（异步）。普通事件（plugin.reload 等）只进内存，避免高频写盘。
            if (persistence != null && AuditPersistence.isSecurityEvent(type)) {
                persistence.record(entry)
            }
            eventHub?.publish("audit.appended", AuditEntry.serializer(), entry)
            for (l in listeners) {
                try {
                    l(entry)
                } catch (t: Throwable) {
                    logger.warn("审计监听器异常 type={}: {}", type, t.message)
                }
            }
        } catch (t: Throwable) {
            logger.warn("写审计日志失败 type={} target={}", type, target, t)
        }
    }

    /**
     * 列出审计条目快照。
     *
     * @param limit 最多返回多少条；0 / 负数视为 [capacity]
     * @param typePrefix 按 [AuditEntry.type] 前缀过滤（如 `"plugin."` 匹配所有插件相关）；空字符串不过滤
     * @param query 在 [AuditEntry.target] / [AuditEntry.message] 上做大小写不敏感包含匹配；空字符串不过滤
     */
    public fun snapshot(
        limit: Int = 200,
        typePrefix: String = "",
        query: String = "",
    ): List<AuditEntry> {
        val effectiveLimit = if (limit <= 0) capacity else limit
        val q = query.lowercase()
        val all = synchronized(lock) { buffer.toList() }
        // 倒序取最近的 N 条；过滤后再 take，保证返回数量稳定
        return all.asReversed()
            .asSequence()
            .filter { typePrefix.isEmpty() || it.type.startsWith(typePrefix) }
            .filter {
                q.isEmpty() ||
                    it.target.lowercase().contains(q) ||
                    it.message.lowercase().contains(q)
            }
            .take(effectiveLimit)
            .toList()
    }

    /** 仅测试用：清空缓冲区。 */
    internal fun clear() {
        synchronized(lock) { buffer.clear() }
    }

    /** 仅测试用：当前大小。 */
    internal fun size(): Int = synchronized(lock) { buffer.size }
}
