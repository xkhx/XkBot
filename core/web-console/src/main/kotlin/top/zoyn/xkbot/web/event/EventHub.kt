package top.zoyn.xkbot.web.event

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.serializer
import org.slf4j.LoggerFactory

/**
 * `/ws/events` 推送帧（API-CONTRACT §3）：`{"topic": "...", "ts": 1730000000000, "data": {...}}`。
 */
@Serializable
public data class EventFrame(
    val topic: String,
    val ts: Long,
    val data: JsonElement,
)

/**
 * `bot.state` 事件数据（API-CONTRACT §3）：Bot 上线 / 下线。
 */
@Serializable
public data class BotStateEvent(
    val selfId: Long,
    val connected: Boolean,
    val sessionLabel: String = "",
)

/**
 * `plugin.state` 事件数据（API-CONTRACT §3）：插件加载 / 卸载 / 重载开始 / 失败。
 * [state]：`enabled` / `reloading` / `unloaded` / `failed`。
 */
@Serializable
public data class PluginStateEvent(
    val id: String,
    val state: String,
    val version: String? = null,
)

/** `requests.changed` 事件数据（API-CONTRACT §3）：当前待处理申请数。 */
@Serializable
public data class RequestsChangedEvent(val pending: Int)

/**
 * 控制台统一事件通道。
 *
 * - 内部是 `MutableSharedFlow(extraBufferCapacity = 256, onBufferOverflow = DROP_OLDEST)`：
 *   [publish] 永不挂起、永不阻塞业务路径；订阅者跟不上时丢最旧的帧（前端收到事件只做"重取"，丢帧可接受）
 * - 没有订阅者时发布的事件直接丢弃（不做回放）
 *
 * 已用 topic：`audit.appended`、`bot.state`、`plugin.state`、`requests.changed`、`ui.manifest.changed`、
 * `plugin.{id}.{topic}`。
 *
 * 用法：
 * ```kotlin
 * eventHub.publish("requests.changed", buildJsonObject { put("pending", 3) })
 * eventHub.publish("bot.state", BotStateEvent(selfId, connected = false, sessionLabel = label))
 * eventHub.subscribe(TopicFilter.parse("plugin.signin.*")).collect { frame -> ... }
 * ```
 */
public class EventHub(
    private val json: Json = DEFAULT_JSON,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    public companion object {
        public const val BUFFER_CAPACITY: Int = 256
        internal val DEFAULT_JSON: Json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
        private val logger = LoggerFactory.getLogger(EventHub::class.java)
    }

    private val flow = MutableSharedFlow<EventFrame>(
        replay = 0,
        extraBufferCapacity = BUFFER_CAPACITY,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** 原始事件流（全部 topic）。 */
    public val events: SharedFlow<EventFrame> = flow.asSharedFlow()

    /** 当前订阅者数量（诊断用）。 */
    public val subscriberCount: Int get() = flow.subscriptionCount.value

    /** 发布一条事件。不挂起、不抛异常。 */
    public fun publish(topic: String, data: JsonElement) {
        if (topic.isBlank()) return
        flow.tryEmit(EventFrame(topic = topic, ts = clock(), data = data))
    }

    /** 用指定序列化器把 [data] 编码后发布。序列化失败只打 warn。 */
    public fun <T> publish(topic: String, serializer: KSerializer<T>, data: T) {
        val element = try {
            json.encodeToJsonElement(serializer, data)
        } catch (t: Throwable) {
            logger.warn("事件序列化失败 topic={}: {}", topic, t.message)
            return
        }
        publish(topic, element)
    }

    /** 发布 `@Serializable` 对象。 */
    public inline fun <reified T> publish(topic: String, data: T) {
        publish(topic, serializer<T>(), data)
    }

    /** 订阅匹配 [filter] 的事件。 */
    public fun subscribe(filter: TopicFilter = TopicFilter.ALL): Flow<EventFrame> =
        if (filter.matchesAll) events else events.filter { filter.matches(it.topic) }
}

/**
 * 主题过滤器（API-CONTRACT §3 的 `topics=a,b,plugin.signin.*`）。
 *
 * - 逗号分隔多个模式，任一命中即推送；省略 / 空 = 全部主题
 * - `*` 只能作为**末段**单独出现（`plugin.signin.*`），匹配该前缀下一段或多段：
 *   `plugin.signin.*` 命中 `plugin.signin.updated`、`plugin.signin.a.b`，不命中 `plugin.signin` 本身
 * - 单独的 `*` 匹配全部
 * - 非法模式（`*` 出现在非末段，或 `sign*` 这种段内通配）被忽略；全部非法时什么都不匹配
 */
public class TopicFilter private constructor(
    private val exact: Set<String>,
    private val prefixes: List<String>,
    public val matchesAll: Boolean,
) {
    public fun matches(topic: String): Boolean {
        if (matchesAll) return true
        if (topic in exact) return true
        return prefixes.any { topic.startsWith(it) && topic.length > it.length }
    }

    public companion object {
        public val ALL: TopicFilter = TopicFilter(emptySet(), emptyList(), matchesAll = true)

        /** 解析查询参数 `topics`；null / 空白 = 全部。 */
        public fun parse(raw: String?): TopicFilter {
            if (raw.isNullOrBlank()) return ALL
            val exact = mutableSetOf<String>()
            val prefixes = mutableListOf<String>()
            for (part in raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                if (part == "*") return ALL
                val segments = part.split('.')
                if (segments.any { it.isEmpty() }) continue
                val starAt = segments.indexOfFirst { it.contains('*') }
                when {
                    starAt < 0 -> exact += part
                    starAt == segments.lastIndex && segments.last() == "*" ->
                        prefixes += part.dropLast(1) // 保留末尾的 '.'
                    else -> Unit // 非法：* 不在末段或段内混用
                }
            }
            return TopicFilter(exact, prefixes, matchesAll = false)
        }
    }
}
