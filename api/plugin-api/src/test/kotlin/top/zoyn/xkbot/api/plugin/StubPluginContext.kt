package top.zoyn.xkbot.api.plugin

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.tree.LiteralCommandNode
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.bot.MessageReceipt
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ExecuteResult
import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.config.ConfigSerializer
import top.zoyn.xkbot.api.config.ConfigSource
import top.zoyn.xkbot.api.config.ConfigStore
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.message.Message
import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.PermissionDeclaration
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.scheduler.TaskHandle
import top.zoyn.xkbot.api.storage.KeyValueStore
import top.zoyn.xkbot.api.storage.StorageService
import top.zoyn.xkbot.api.web.WebUi
import java.nio.file.Path
import java.nio.file.Paths
import javax.sql.DataSource
import kotlin.reflect.KClass
import kotlin.time.Duration

/** 仅给 plugin-api 测试用：所有依赖都是 no-op，避免拉一坨实现层依赖。 */
internal class StubPluginContext(
    override val description: PluginDescription = PluginDescription(
        id = "stub", name = "Stub", version = "0.0.0",
        main = "stub.Main",
    ),
    /** Web 控制台未启用时的 no-op（available = false）；测试可换成记录型实现。 */
    override val web: WebUi = WebUi.NOOP,
) : PluginContext {
    override val dataDirectory: Path = Paths.get(".")
    override val logger: Logger = LoggerFactory.getLogger("Plugin.stub")
    override val bot: BotClient = StubBotClient
    override val eventBus: EventBus = StubEventBus
    override val commands: CommandRegistry = StubCommandRegistry
    override val permissionService: PermissionService = StubPermissionService
    override val permissionRegistry: PermissionRegistry = StubPermissionRegistry
    override val configLoader: ConfigLoader = StubConfigLoader
    override val configSerializer: ConfigSerializer = StubConfigSerializer
    override val configStore: ConfigStore = StubConfigStore
    override val storage: StorageService = StubStorageService
    override val scheduler: Scheduler = StubScheduler
    override val services: ServiceRegistry = StubServiceRegistry()
    override val resourceScope: PluginResourceScope = PluginResourceScope("stub", logger)
}

private object StubBotClient : BotClient {
    override suspend fun sendPrivateMessage(userId: Long, message: Message) = MessageReceipt()
    override suspend fun sendGroupMessage(groupId: Long, message: Message) = MessageReceipt()
}

private object StubEventBus : EventBus {
    override fun <E : Event> subscribe(eventType: Class<E>, priority: EventPriority, listener: suspend (E) -> Unit) =
        ListenerRegistration { /* no-op */ }
    override suspend fun publish(event: Event) = Unit
}

private object StubCommandRegistry : CommandRegistry {
    private val d = CommandDispatcher<CommandSource>()
    override fun dispatcher() = d
    override fun register(node: LiteralCommandNode<CommandSource>) = AutoCloseable { /* no-op */ }
    override suspend fun execute(payload: String, source: CommandSource) = ExecuteResult.NotMatched
}

private object StubPermissionService : PermissionService {
    override suspend fun hasPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = false
    override suspend fun setPermission(subject: PermissionSubject, node: String, value: Boolean, ctx: ContextSet) = Unit
    override suspend fun unsetPermission(subject: PermissionSubject, node: String, ctx: ContextSet) = Unit
}

private object StubPermissionRegistry : PermissionRegistry {
    override fun register(permission: PermissionDeclaration) = Unit
    override fun defaultValue(node: String): Boolean? = null
    override fun all(): List<PermissionDeclaration> = emptyList()
}

private object StubConfigLoader : ConfigLoader {
    override fun <T : Any> load(klass: KClass<T>, source: ConfigSource): T =
        throw UnsupportedOperationException("stub")
}

private object StubConfigSerializer : ConfigSerializer {
    override fun render(value: Any): String = "# stub"
}

private object StubConfigStore : ConfigStore {
    override fun <T : Any> load(klass: KClass<T>, file: String): T =
        throw UnsupportedOperationException("stub")

    override fun save(file: String, value: Any) = Unit

    override fun <T : Any> update(klass: KClass<T>, file: String, transform: (T) -> T): T =
        throw UnsupportedOperationException("stub")
}

private object StubStorageService : StorageService {
    override fun dataSource(): DataSource = throw UnsupportedOperationException("stub")
    override fun pluginDataSource(pluginId: String): DataSource = throw UnsupportedOperationException("stub")
    override fun database(): org.jetbrains.exposed.v1.jdbc.Database = throw UnsupportedOperationException("stub")
    override fun kv(): KeyValueStore = throw UnsupportedOperationException("stub")
}

private object StubScheduler : Scheduler {
    override fun schedule(delay: Duration, block: suspend () -> Unit): TaskHandle = NoopHandle
    override fun repeat(initialDelay: Duration, period: Duration, block: suspend () -> Unit): TaskHandle = NoopHandle
    override fun run(block: suspend () -> Unit): TaskHandle = NoopHandle
}

private object NoopHandle : TaskHandle {
    override val isActive: Boolean = false
    override fun cancel() = Unit
}

private class StubServiceRegistry : ServiceRegistry {
    override fun <T : Any> registerService(klass: KClass<T>, service: T) = AutoCloseable { /* no-op */ }
    override fun <T : Any> getService(klass: KClass<T>): T? = null
}
