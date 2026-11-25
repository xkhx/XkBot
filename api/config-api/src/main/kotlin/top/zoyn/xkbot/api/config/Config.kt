package top.zoyn.xkbot.api.config

import top.zoyn.xkbot.api.event.Event
import java.nio.file.Path
import kotlin.reflect.KClass

/**
 * 标记插件中的字段，让框架在 onLoad 时把对应配置注入进来。
 *
 * 字段必须是 `lateinit var`，类型为带主构造器且所有字段都有默认值的 Kotlin data class。
 * 框架会在以下时机操作: 
 * - 加载阶段（[XkBotPlugin.onLoad] 之前）: 
 *   - 若 `plugins/<id>/<file>` 存在，按文件加载并注入；
 *   - 若不存在，构造默认实例并反向序列化为 HOCON 写盘，再注入；
 * - 文件被外部修改时通过 [ConfigReloadEvent] 触发热重载，自动写回字段。
 *
 * @param key 配置子键。
 *   - 空字符串（默认）: 对应文件 `plugins/<id>/config.conf`。
 *   - 非空: 对应文件 `plugins/<id>/<key>.conf`，并以 `<key>` 作为文件名（不含扩展）。
 */
@Target(AnnotationTarget.FIELD, AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
public annotation class Config(public val key: String = "")

/**
 * 给 `@Config` 数据类的字段补充 Web 控制台配置表单（Tier 0）的展示信息。普通运行时注解，
 * 不要求数据类带 `@Serializable`。标在主构造参数上即可（也接受属性 / 字段）。
 *
 * ```kotlin
 * data class SigninConfig(
 *     @WebField(label = "每日奖励下限", help = "单位：积分", order = 1)
 *     val rewardMin: Int = 5,
 *     @WebField(label = "API 密钥", secret = true)
 *     val apiKey: String = "",
 * )
 * ```
 *
 * @param label 显示名；空串时前端用字段名
 * @param help 字段说明
 * @param secret 敏感字段：读取时返回 `"******"`，提交 `"******"` 视为不修改
 * @param order 排序，小的在前；相同时按声明顺序
 * @param multiline 字符串字段用多行文本框（`textarea`）
 */
@Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD)
@Retention(AnnotationRetention.RUNTIME)
public annotation class WebField(
    public val label: String = "",
    public val help: String = "",
    public val secret: Boolean = false,
    public val order: Int = 0,
    public val multiline: Boolean = false,
)

/** 配置加载来源；本轮主要使用 [ConfigSource.File]。 */
public sealed interface ConfigSource {
    public data class File(public val path: Path) : ConfigSource
    public data class Classpath(public val resource: String) : ConfigSource
}

/** 通用配置加载器。 */
public interface ConfigLoader {
    public fun <T : Any> load(klass: KClass<T>, source: ConfigSource): T
}

public inline fun <reified T : Any> ConfigLoader.load(source: ConfigSource): T = load(T::class, source)

/**
 * 插件配置读写仓库。
 *
 * 该接口面向插件自己的数据目录，所有 [file] 都应被实现限制在插件数据目录内。
 * 第一版只提供整体对象级读写 / 更新能力，推荐配合 Kotlin data class 的 `copy(...)` 使用。
 */
public interface ConfigStore {
    /** 从插件配置文件加载 [klass] 类型的配置对象。 */
    public fun <T : Any> load(klass: KClass<T>, file: String = "config.conf"): T

    /** 把 [value] 作为完整配置对象写入插件配置文件。 */
    public fun save(file: String = "config.conf", value: Any)

    /** 读取当前配置，经过 [transform] 生成新配置，写回文件并返回新对象。 */
    public fun <T : Any> update(
        klass: KClass<T>,
        file: String = "config.conf",
        transform: (T) -> T,
    ): T
}

public inline fun <reified T : Any> ConfigStore.load(file: String = "config.conf"): T = load(T::class, file)

public inline fun <reified T : Any> ConfigStore.update(
    file: String = "config.conf",
    noinline transform: (T) -> T,
): T = update(T::class, file, transform)

/**
 * 配置反向序列化器。把 Kotlin data class 实例渲染为 HOCON 文本，便于"首次启用时把默认实例写盘"。
 */
public interface ConfigSerializer {
    /** 把 [value] 渲染为 HOCON 文本，结尾包含换行。 */
    public fun render(value: Any): String
}

/** 配置热重载事件。 */
public data class ConfigReloadEvent(
    public val source: ConfigSource,
    override val timestamp: Long = System.currentTimeMillis(),
) : Event
