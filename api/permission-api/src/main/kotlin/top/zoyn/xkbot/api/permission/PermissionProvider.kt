package top.zoyn.xkbot.api.permission

import org.slf4j.Logger
import top.zoyn.xkbot.api.event.EventBus
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext

/** Provider 启动期可用的运行环境。 */
public interface ProviderEnv {
    /** 框架数据目录（如 `data/`）；Provider 可在其下建子目录。 */
    public val dataDirectory: Path

    /** 配置子树（仅本 Provider 段）。键值用 dotted 形式。 */
    public val configSnapshot: Map<String, Any?>

    /** 公共 logger。 */
    public val logger: Logger

    /** 协程调度上下文，建议挂载到长生命周期 SupervisorJob。 */
    public val coroutineContext: CoroutineContext

    /** 框架 ClassLoader，便于 Provider 反射加载自身类。 */
    public val classLoader: ClassLoader

    /**
     * 框架 `EventBus`，Provider 可向其发布事件（如 [PermissionChangedEvent]）。
     * 默认 `null`: noop / 测试场景下 Provider 不发事件，调用方按需判空。
     */
    public val eventBus: EventBus? get() = null
}

/**
 * Provider 能力枚举，便于业务通过 `supports(cap)` 查询。
 *
 * 新增常量会追加在末尾；后面标 `@Deprecated` 的几个是 LuckPerms 时代的旧值，
 * **仅为兼容已编译的老插件而保留**（删除会让引用它们的插件抛 `NoSuchFieldError`）。
 */
public enum class PermissionCapability {
    GROUPS,
    INHERITANCE,
    TEMPORARY_NODES,

    /** 支持按群作用域授权。 */
    GROUP_SCOPE,

    @Deprecated("LuckPerms 时代的旧能力，xkperm 不再声明")
    TRACKS,

    @Deprecated("LuckPerms 时代的旧能力，xkperm 不再声明")
    META,

    @Deprecated("LuckPerms 时代的旧能力，xkperm 不再声明")
    CONTEXTS,

    @Deprecated("LuckPerms 时代的旧能力，xkperm 不再声明")
    WEB_EDITOR,
}

/**
 * 权限 SPI。`xkperm` 是默认实现；插件可注册自定义实现；内置 `noop` 兜底。
 */
public interface PermissionProvider {
    public val id: String
    public val displayName: String

    /**
     * Logger / 日志展示用的简短标签。默认把 [id] 首字母大写（`xkperm` → `Xkperm`）。
     * 各 provider 可自行 override 出更规范的写法（xkperm 是 `XkPerm`）。
     *
     * 与 [id] 分离: [id] 是配置文件 / 注册中心 key，必须保持小写稳定；[logTag] 仅影响
     * `[Permission.<tag>]` 在控制台日志里的视觉。
     */
    public val logTag: String
        get() = id.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

    public suspend fun start(env: ProviderEnv)
    public suspend fun stop()

    public suspend fun userOf(qq: Long): PermissionSubject = UserSubject(qq)
    public suspend fun groupOf(name: String): PermissionGroup? = null
    public suspend fun groups(): List<PermissionGroup> = emptyList()

    public suspend fun check(subject: PermissionSubject, node: String, ctx: ContextSet): Tristate
    public suspend fun setNode(subject: PermissionSubject, node: String, value: Tristate, ctx: ContextSet)
    public suspend fun meta(subject: PermissionSubject, key: String, ctx: ContextSet): String? = null

    public fun supports(capability: PermissionCapability): Boolean = false

    /** 写操作入口；不支持管理的 Provider 返回 null（默认）。 */
    public fun admin(): PermissionAdmin? = null
}
