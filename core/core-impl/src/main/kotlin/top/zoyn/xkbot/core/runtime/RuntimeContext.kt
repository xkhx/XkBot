package top.zoyn.xkbot.core.runtime

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.PluginErrorEvent
import top.zoyn.xkbot.api.lifecycle.LifecycleEvent
import top.zoyn.xkbot.api.lifecycle.LifecycleState
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.core.bot.BotRegistry
import top.zoyn.xkbot.core.bus.SharedFlowEventBus
import top.zoyn.xkbot.core.scheduler.CoroutineScheduler
import top.zoyn.xkbot.core.service.SimpleServiceRegistry
import top.zoyn.xkbot.api.plugin.ServiceRegistry

/**
 * 框架运行时容器。
 *
 * 持有事件总线、Bot 注册中心、调度器、服务注册中心，并暴露生命周期钩子。
 */
public class RuntimeContext public constructor() : AutoCloseable {

    private val logger = LoggerFactory.getLogger(RuntimeContext::class.java)

    private val supervisor = SupervisorJob()

    /**
     * 协程作用域兜底异常处理器。
     *
     * 用 [scope].launch 异步发布事件，避免 runBlocking 阻塞调度器线程；
     * 监听器内若再抛异常仅记日志，不会重新进入本 handler 形成级联。
     */
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        logger.error("协程作用域捕获到未处理异常", throwable)
        // 用 launch 异步发布，不阻塞当前线程
        scope.launch {
            try {
                // 从异常栈找所属插件；拿不到保留 <runtime>
                val pluginId = PluginAttribution.fromThrowable(throwable) ?: "<runtime>"
                eventBus.publish(PluginErrorEvent(pluginId = pluginId, cause = throwable))
            } catch (e: Throwable) {
                // 监听器内再抛异常时不让级联进入本 handler
                logger.warn("发布 PluginErrorEvent 失败: {}", e.message)
            }
        }
    }

    public val scope: CoroutineScope = CoroutineScope(supervisor + Dispatchers.Default + exceptionHandler)

    public val eventBus: EventBus = SharedFlowEventBus(scope)
    public val bots: BotRegistry = BotRegistry()
    public val scheduler: Scheduler = CoroutineScheduler(scope)
    public val services: ServiceRegistry = SimpleServiceRegistry()

    public var state: LifecycleState = LifecycleState.STOPPED
        private set

    public suspend fun moveTo(state: LifecycleState) {
        this.state = state
        eventBus.publish(LifecycleEvent(state))
    }

    override fun close() {
        scope.cancel()
    }
}
