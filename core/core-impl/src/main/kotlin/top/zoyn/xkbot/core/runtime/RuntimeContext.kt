package top.zoyn.xkbot.core.runtime

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import kotlinx.coroutines.runBlocking

/**
 * 框架运行时容器。
 *
 * 持有事件总线、Bot 注册中心、调度器、服务注册中心，并暴露生命周期钩子。
 */
public class RuntimeContext public constructor() : AutoCloseable {

    private val logger = LoggerFactory.getLogger(RuntimeContext::class.java)

    private val supervisor = SupervisorJob()
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        logger.error("协程作用域捕获到未处理异常", throwable)
        runBlocking {
            try {
                eventBus.publish(PluginErrorEvent(pluginId = "<runtime>", cause = throwable))
            } catch (ignored: Throwable) {
                // 防止级联抛错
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
