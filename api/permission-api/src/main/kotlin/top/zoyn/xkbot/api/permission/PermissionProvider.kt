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
     * 框架 `EventBus`，Provider 可向其发布事件（M6b-4 起 LP 适配器用于桥接 NodeMutate 等）。
     * 默认 `null`: noop / 测试场景下 Provider 不发事件，调用方按需判空。
     */
    public val eventBus: EventBus? get() = null
}

/** Provider 能力枚举，便于业务通过 `supports(cap)` 查询。 */
public enum class PermissionCapability {
    GROUPS, INHERITANCE, TEMPORARY_NODES, TRACKS, META, CONTEXTS, WEB_EDITOR
}

/**
 * 权限 SPI。LuckPerms 是默认主实现；插件可注册自定义实现；内置 `noop` 兜底。
 */
public interface PermissionProvider {
    public val id: String
    public val displayName: String

    /**
     * Logger / 日志展示用的简短标签。默认把 [id] 首字母大写（`luckperms` → `Luckperms`）。
     * 各 provider 可自行 override 出更规范的写法（LP 是 `LuckPerms`、骆驼峰）。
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
}
