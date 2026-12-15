package top.zoyn.xkbot.api.plugin

import com.mojang.brigadier.tree.LiteralCommandNode
import org.slf4j.Logger
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.cooldown.Cooldown
import top.zoyn.xkbot.api.command.cooldown.CooldownBuilder
import top.zoyn.xkbot.api.command.dsl.LiteralBuilder
import top.zoyn.xkbot.api.config.Config
import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.config.ConfigSerializer
import top.zoyn.xkbot.api.config.ConfigStore
import top.zoyn.xkbot.api.event.Event
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.event.EventPriority
import top.zoyn.xkbot.api.event.ListenerRegistration
import top.zoyn.xkbot.api.event.subscribe
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.storage.StorageService
import top.zoyn.xkbot.api.web.WebUi
import top.zoyn.xkbot.api.web.WebUiBuilder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.reflect.KClass
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.memberProperties
import kotlin.reflect.jvm.javaField

/**
 * XkBot 插件入口。jar 根路径 `xkbot-plugin.json` 的 `main` 必须继承该类。
 *
 * 生命周期: 
 * 1. 框架反射构造插件实例（无参构造函数）。
 * 2. 框架调用 [injectContext] 注入运行上下文，之后 [context]、[logger] 等成员可用。
 * 3. 框架按拓扑顺序调用 [onLoad]，让插件准备好被其他插件使用（注册服务、迁移自家 schema）。
 * 4. 所有插件 [onLoad] 完毕后，框架按拓扑顺序调用 [onEnable]，此时可注册命令 / 订阅事件 /
 *    使用其他插件的服务。
 * 5. 关停时，框架按反向拓扑顺序先 cancel 插件作用域，再调用 [onDisable]，最后统一关闭通过
 *    框架 DSL 注册的所有 handle（命令、事件、服务、配置 reload 等）。
 *
 * 资源回收: 通过 [commands]、[on]、[cooldown]、[registerService] 等基类 helper 注册的资源会
 * 自动登记到 [resourceScope]，disable 时框架统一关闭；插件作者无需再维护 closeables 列表。
 * 自行 `new` 出来的非框架资源仍由插件在 [onDisable] 中自己 close。
 */
public abstract class XkBotPlugin {

    private var _context: PluginContext? = null

    /**
     * 运行上下文。框架在调用 [onLoad] 前注入。
     *
     * 在 [injectContext] 之前访问会抛 [IllegalStateException]，错误清晰。
     */
    public val context: PluginContext
        get() = _context
            ?: error("PluginContext 尚未注入；请勿在 init 块或构造器中访问 context / logger / dataDir 等成员。")

    /**
     * 框架启动期注入运行上下文。仅由 [JarPluginManager 等加载器调用]，重复注入会抛错。
     *
     * 之所以暴露为 public: plugin-loader 在另一个 Gradle 模块，无法访问 `internal set`。
     */
    public fun injectContext(context: PluginContext) {
        check(_context == null) { "PluginContext 已注入，禁止重复注入。" }
        _context = context
    }

    // ---------- 便捷成员 ----------

    public val logger: Logger get() = context.logger
    public val dataDir: Path get() = context.dataDirectory
    public val description: PluginDescription get() = context.description
    public val configStore: ConfigStore get() = context.configStore

    /** 资源表；外部通常不需要直接访问，但 inline helper 需要它对外可见。 */
    public val resourceScope: PluginResourceScope get() = context.resourceScope

    // ---------- 命令 DSL ----------

    /**
     * 注册一条顶层命令。返回根节点，但插件作者**不需要**手动持有它——框架会自动登记到资源表，
     * 在 disable 时统一注销。
     *
     * [aliases] 可选别名列表，每个别名注册一个同结构的独立节点: 
     * ```kotlin
     * commands("ping", aliases = listOf("p")) { ... }
     * // /ping 和 /p 都能触发
     * ```
     *
     * 等价于 `context.commands.register(commands(name, block))` 并自动 track。
     */
    public fun commands(
        name: String,
        aliases: List<String> = emptyList(),
        block: LiteralBuilder.() -> Unit,
    ): LiteralCommandNode<CommandSource> {
        val node = top.zoyn.xkbot.api.command.dsl.commands(name, block)
        val handle = context.commands.register(node)
        resourceScope.track(handle, PluginResourceScope.KIND_COMMAND)
        resourceScope.trackCommandName(name)
        for (alias in aliases) {
            val aliasNode = top.zoyn.xkbot.api.command.dsl.commands(alias, block)
            val aliasHandle = context.commands.register(aliasNode)
            resourceScope.track(aliasHandle, PluginResourceScope.KIND_COMMAND)
            resourceScope.trackCommandName(alias)
            top.zoyn.xkbot.api.command.dsl.CommandDescriptionRegistry.registerAlias(alias, name)
        }
        return node
    }

    /**
     * 订阅事件，自动登记到资源表。disable 时框架自动 unregister。
     *
     * handler 的 receiver 是插件自身（`this`），因此可以直接调用基类的
     * [hasPermission] 等便捷方法: 
     * ```kotlin
     * on<GroupMessageEvent> { event ->
     *     if (hasPermission(event, "myplugin.vip")) {
     *         event.reply("VIP")
     *     }
     * }
     * ```
     *
     * 同样的，返回值仅供需要时手动 unregister 用，**通常忽略即可**。
     *
     * @param receiveCancelled 为 true 时，事件被前序监听器 `cancel()` 后仍会调用本 handler
     *   （统计 / 日志类用）；默认 false 表示消息被别的插件认领后本插件不再收到。
     */
    public inline fun <reified E : Event> on(
        priority: EventPriority = EventPriority.NORMAL,
        receiveCancelled: Boolean = false,
        noinline handler: suspend XkBotPlugin.(E) -> Unit,
    ): ListenerRegistration {
        val plugin = this
        val reg = context.eventBus.subscribe<E>(priority, receiveCancelled) { event -> handler(plugin, event) }
        val closeable = AutoCloseable { reg.unregister() }
        resourceScope.track(closeable, PluginResourceScope.KIND_LISTENER)
        return reg
    }

    /**
     * 带过滤条件的事件订阅。只有 [filter] 返回 true 时才执行 [handler]。
     *
     * ```kotlin
     * on<GroupMessageEvent>(filter = { it.groupId == 123456L }) { event ->
     *     event.reply("只在这个群生效")
     * }
     * ```
     *
     * @param receiveCancelled 同另一个 [on] 重载：true 时事件被取消后仍会调用。
     */
    public inline fun <reified E : Event> on(
        priority: EventPriority = EventPriority.NORMAL,
        receiveCancelled: Boolean = false,
        noinline filter: (E) -> Boolean,
        noinline handler: suspend XkBotPlugin.(E) -> Unit,
    ): ListenerRegistration {
        val plugin = this
        val reg = context.eventBus.subscribe<E>(priority, receiveCancelled) { event ->
            if (filter(event)) handler(plugin, event)
        }
        val closeable = AutoCloseable { reg.unregister() }
        resourceScope.track(closeable, PluginResourceScope.KIND_LISTENER)
        return reg
    }

    // ---------- 冷却 DSL ----------
    //
    // 节点级 cooldown { user(...) / group(...) / global(...) / bot(...) / key {} } 在
    // command-api 的 LiteralBuilder / ArgBuilder 内提供；本基类仅暴露具名共享冷却的
    // cooldown(name){} 工厂方法，方便插件作者把同一桶挂到多个命令节点。
    //
    // ---------------------------------------------------------------

    /** 创建并登记一个具名冷却。 */
    public fun cooldown(name: String, block: CooldownBuilder.() -> Unit): Cooldown {
        return top.zoyn.xkbot.api.command.cooldown.cooldown(name, block)
            .also { resourceScope.track(AutoCloseable { it.resetAll() }) }
    }

    // ---------- 服务注册 ----------

    /** 注册一个跨插件可见的服务，自动登记到资源表。 */
    public fun <T : Any> registerService(klass: KClass<T>, service: T): AutoCloseable {
        val handle = context.services.registerService(klass, service)
        resourceScope.track(handle, PluginResourceScope.KIND_SERVICE)
        return handle
    }

    public inline fun <reified T : Any> registerService(service: T): AutoCloseable =
        registerService(T::class, service)

    // ---------- Web 控制台页面 ----------

    /**
     * 注册插件自有的 Web 页面、总览小组件、数据源与动作（DESIGN §3）。每次注册返回的句柄都自动
     * 登记到 [resourceScope]（kind = `web`），插件禁用 / 重载时自动注销。Web 控制台未启用时全部为 no-op。
     *
     * ```kotlin
     * webUi {
     *     dataSource("summary") { SummaryDto(repo.countToday()) }
     *     action("resetUser") { call -> repo.reset(call.body<ResetRequest>().qq); ActionResult.ok("已清零") }
     *     page("dashboard", title = "签到看板", icon = "chart") {
     *         grid(columns = 4) { stat("今日签到", bind = "summary.today", unit = "人") }
     *     }
     * }
     * ```
     *
     * 详见 docs/plugin-web-pages.md。
     */
    public fun webUi(block: WebUiBuilder.() -> Unit) {
        val scope = resourceScope
        WebUiBuilder(context.web) { handle -> scope.track(handle, PluginResourceScope.KIND_WEB) }.apply(block)
    }

    // ---------- 权限便捷 ----------

    /**
     * 检查消息发送者是否拥有指定权限。Member extension on [MessageEvent]，
     * 在 [on] handler 里可以直接 `event.hasPermission("node")`。
     *
     * ```kotlin
     * on<GroupMessageEvent> { event ->
     *     if (event.hasPermission("myplugin.vip")) {
     *         event.reply("VIP 功能")
     *     }
     * }
     * ```
     */
    public suspend fun top.zoyn.xkbot.api.event.MessageEvent.hasPermission(
        node: String,
        ctx: top.zoyn.xkbot.api.permission.ContextSet = top.zoyn.xkbot.api.permission.ContextSet.EMPTY,
    ): Boolean {
        return context.permissionService.hasPermission(
            top.zoyn.xkbot.api.permission.UserSubject(senderId),
            node,
            ctx,
        )
    }

    /**
     * 检查指定用户是否拥有权限。
     *
     * ```kotlin
     * if (hasPermission(userId, "myplugin.admin")) { ... }
     * ```
     */
    public suspend fun hasPermission(
        userId: Long,
        node: String,
        ctx: top.zoyn.xkbot.api.permission.ContextSet = top.zoyn.xkbot.api.permission.ContextSet.EMPTY,
    ): Boolean {
        return context.permissionService.hasPermission(
            top.zoyn.xkbot.api.permission.UserSubject(userId),
            node,
            ctx,
        )
    }

    // ---------- 配置保存 ----------

    /**
     * 把当前 `@Config` 字段的值序列化为 HOCON 并写回对应文件。
     *
     * 用法: 修改 config 对象后调用 `saveConfig()` 持久化。
     *
     * ```kotlin
     * config = config.copy(greeting = "新问候语")
     * saveConfig()
     * ```
     *
     * 如果指定了 [key]，只保存对应 `@Config(key = "...")` 的字段；
     * 不指定则保存所有 `@Config` 字段。
     */
    public fun saveConfig(key: String? = null) {
        val props = this::class.memberProperties
        for (prop in props) {
            val anno = prop.findAnnotation<Config>()
                ?: prop.javaField?.getAnnotation(Config::class.java)
                ?: continue
            val configKey = anno.key
            if (key != null && configKey != key && !(key.isEmpty() && configKey.isBlank())) continue

            val fileName = if (configKey.isBlank()) "config.conf" else "${configKey}.conf"
            val path = context.dataDirectory.resolve(fileName).toAbsolutePath().normalize()
            val value = try {
                prop.javaField?.let { field ->
                    val original = field.isAccessible
                    try {
                        field.isAccessible = true
                        field.get(this)
                    } finally {
                        field.isAccessible = original
                    }
                }
            } catch (_: Throwable) {
                null
            }
            if (value == null) {
                logger.warn("saveConfig: 字段 {} 值为 null，跳过", prop.name)
                continue
            }
            try {
                val text = context.configSerializer.render(value)
                Files.writeString(path, text)
                logger.debug("saveConfig: 已保存 {} → {}", prop.name, path)
            } catch (t: Throwable) {
                logger.warn("saveConfig: 保存字段 {} 失败: {}", prop.name, t.message, t)
            }
        }
    }

    // ---------- 生命周期 ----------

    /** 阶段 1: 自家数据准备 / 服务注册。默认空实现。 */
    public open suspend fun onLoad(): Unit = Unit

    /** 阶段 2: 注册命令、订阅事件、使用其他插件服务。默认空实现。 */
    public open suspend fun onEnable(): Unit = Unit

    /** 阶段 3: 清理插件自管的非框架资源。默认空实现。 */
    public open suspend fun onDisable(): Unit = Unit
}

/**
 * 插件运行上下文。
 *
 * 框架在 [XkBotPlugin.injectContext] 时塞进去，之后插件可以通过基类 helper 间接使用。
 */
public interface PluginContext {
    public val description: PluginDescription
    public val dataDirectory: Path
    public val logger: Logger

    /**
     * 主动操作通道。
     *
     * 注意：这是一个**懒解析代理**，每次方法调用都会重新解析当前活跃的 [BotClient]。
     * 因此在 `onLoad` / `onEnable` 阶段保存引用是安全的——即便那时 OneBot 还未连接、
     * 拿到的是 NoopBotClient，运行时实际调用 `bot.xxx(...)` 时仍会走到真正连上的实例。
     *
     * 多 Bot 场景下当前实现取第一个连接的 Bot；如需指定 Bot，请用 [BotEvent.bot.client]。
     */
    public val bot: BotClient
    public val eventBus: EventBus
    public val commands: CommandRegistry
    public val permissionService: PermissionService
    public val permissionRegistry: PermissionRegistry
    public val configLoader: ConfigLoader
    public val configSerializer: ConfigSerializer
    /** 插件配置读写仓库；文件路径限定在当前插件数据目录下。 */
    public val configStore: ConfigStore
    public val storage: StorageService
    public val scheduler: Scheduler
    public val services: ServiceRegistry

    /**
     * 框架托管的资源表。基类的 [XkBotPlugin.commands] / [XkBotPlugin.on] 等 helper 通过它登记
     * AutoCloseable，disable 阶段框架统一 closeAll。
     *
     * 高级用例（自管 handle、动态命令）也可以直接 `resourceScope.track(...)` 兜底。
     */
    public val resourceScope: PluginResourceScope

    /**
     * Web 控制台插件页面入口（DESIGN §3.3）。已绑定当前插件 id；Web 控制台未启用时
     * `available = false`，所有注册调用为 no-op。通常用 [XkBotPlugin.webUi] 而不是直接调用。
     */
    public val web: WebUi get() = WebUi.NOOP

    /**
     * 只读聊天历史服务（框架内建能力）。
     *
     * 由框架创建并通过构造参数注入，**不**经过 [services] 查找，也不随插件重载替换。
     * 未启用历史功能时是 [top.zoyn.xkbot.api.history.NoopChatHistoryService]：`status()` 返回
     * `DISABLED`，其余方法抛 [top.zoyn.xkbot.api.history.HistoryException.Disabled]。
     *
     * 提供默认 getter 是为了让旧二进制插件与自定义 `PluginContext` 实现无需改动即可继续工作。
     */
    public val history: top.zoyn.xkbot.api.history.ChatHistoryService
        get() = top.zoyn.xkbot.api.history.NoopChatHistoryService
}
