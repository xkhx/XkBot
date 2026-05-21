package top.zoyn.xkbot.permission.luckperms.lp

import me.lucko.luckperms.common.plugin.AbstractLuckPermsPlugin
import net.luckperms.api.event.EventBus
import net.luckperms.api.event.EventSubscription
import net.luckperms.api.event.node.NodeAddEvent
import net.luckperms.api.event.node.NodeClearEvent
import net.luckperms.api.event.node.NodeMutateEvent
import net.luckperms.api.event.node.NodeRemoveEvent
import org.slf4j.LoggerFactory
import java.util.function.Consumer

/**
 * 把 LP 内部 `EventBus` 关键事件桥接到 framework `EventBus`。
 *
 * 当前桥接: 
 * - [NodeAddEvent]  → framework `LuckPermsNodeMutateEvent(changeKind=ADD)`
 * - [NodeRemoveEvent] → framework `LuckPermsNodeMutateEvent(changeKind=REMOVE)`
 * - [NodeClearEvent] → framework `LuckPermsNodeMutateEvent(changeKind=CLEAR)`
 *
 * **跨 ClassLoader 边界**: [publishSink] 是 framework-CL 注入的 lambda；本 bridge 把 LP
 * 事件提取为值类型（String / List<String>）后调用 sink，由 framework 端负责构造 framework
 * 事件类并 publish 到框架 EventBus。
 *
 * **类加载约束**: 本类由 lp-CL 加载（LP 事件类型在 lp-CL）。
 *
 * @param plugin lp-CL 加载的 [BotLuckPermsPlugin] 实例；通过 `apiProvider.eventBus` 拿到
 *   订阅入口
 * @param publishSink (changeKind, targetType, targetIdentifier, nodesAfter) → Unit
 *   - changeKind: `"ADD"` / `"REMOVE"` / `"CLEAR"`
 *   - targetType: `"USER"` / `"GROUP"`
 *   - targetIdentifier: USER 时是 LP 内部 UUID 字符串，GROUP 时是组名
 *   - nodesAfter: 变更后 target 持有的节点 key 列表
 */
internal class LuckPermsEventBridge(
    private val plugin: BotLuckPermsPlugin,
    private val publishSink: (String, String, String, List<String>) -> Unit,
) : AutoCloseable {

    private val logger = LoggerFactory.getLogger("LuckPerms.EventBridge")
    private val subscriptions: MutableList<EventSubscription<*>> = mutableListOf()

    fun start() {
        // AbstractLuckPermsPlugin.getApiProvider() 返回 LuckPermsApiProvider；
        // 其 getEventBus() 返回 AbstractEventBus<?>，向上转型为 LP API EventBus 订阅
        val abstractPlugin: AbstractLuckPermsPlugin = plugin
        val bus: EventBus = abstractPlugin.apiProvider.eventBus

        subscriptions += bus.subscribe(NodeAddEvent::class.java, Consumer { e -> dispatch("ADD", e) })
        subscriptions += bus.subscribe(NodeRemoveEvent::class.java, Consumer { e -> dispatch("REMOVE", e) })
        subscriptions += bus.subscribe(NodeClearEvent::class.java, Consumer { e -> dispatch("CLEAR", e) })

        logger.debug("LP EventBus 已订阅 {} 个事件类型", subscriptions.size)
    }

    private fun dispatch(kind: String, e: NodeMutateEvent) {
        try {
            val targetType = if (e.isUser) "USER" else "GROUP"
            val targetIdentifier = e.target.identifier.name
            val nodesAfter = e.dataAfter.map { it.key }
            publishSink(kind, targetType, targetIdentifier, nodesAfter)
        } catch (t: Throwable) {
            // 桥接异常不应影响 LP 内部事件链路
            logger.warn("LP 事件桥接失败 kind={} target={}: {}", kind, e.target.identifier.name, t.message, t)
        }
    }

    override fun close() {
        subscriptions.forEach { runCatching { it.close() } }
        subscriptions.clear()
    }
}
