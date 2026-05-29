package top.zoyn.xkbot.core.message

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import top.zoyn.xkbot.api.message.Message
import java.time.Duration

/**
 * 最近消息缓存：按 `messageId` 索引最近收到的消息内容。
 *
 * 主要用途：撤回事件回填原文。OneBot 侧 `get_msg` 对已撤回消息很多实现查不到，
 * 框架自己缓存一份 → dispatcher 在创建 [GroupMessageRecallEvent] /
 * [PrivateMessageRecallEvent] 时回填 `originalMessage` 字段，支撑"防撤回"类插件。
 *
 * 参数选取：
 * - 容量 2000：高活跃群一晚上消息数量级 2-3k，2000 足以覆盖大多数撤回窗口
 * - `expireAfterWrite=10 分钟`：QQ 撤回限制是 2 分钟内，10 分钟绰绰有余且占用可控
 *
 * 全局单例（与 [top.zoyn.xkbot.core.service.CommandStats] 同模式），由 dispatcher 直接访问，
 * 避免改动 PluginContext 注入链。
 *
 * 仅前向：bot 主动 send 的消息**不**入缓存。撤回自家消息的场景较少；如需后续扩展，
 * 可在 BotClient.send 后调 [put]。
 */
public object RecentMessageCache {

    private val cache: Cache<String, Message> = Caffeine.newBuilder()
        .expireAfterWrite(Duration.ofMinutes(10))
        .maximumSize(2_000)
        .build()

    /** 写入消息。messageId 为空字符串时静默跳过（避免空 key 污染）。 */
    public fun put(messageId: String, message: Message) {
        if (messageId.isEmpty()) return
        cache.put(messageId, message)
    }

    /** 查询消息内容；找不到（未缓存 / 已过期 / 已驱逐）返回 null。 */
    public fun get(messageId: String): Message? {
        if (messageId.isEmpty()) return null
        return cache.getIfPresent(messageId)
    }

    /** 当前缓存大小估算值（仅诊断 / 测试用）。 */
    internal fun size(): Long = cache.estimatedSize()

    /** 仅测试用：清空缓存。 */
    internal fun clear() {
        cache.invalidateAll()
    }
}
