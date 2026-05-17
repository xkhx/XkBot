package top.zoyn.xkbot.api.config

import top.zoyn.xkbot.api.event.Event
import java.nio.file.Path
import kotlin.reflect.KClass

/**
 * 标记插件中的字段，让框架在 onLoad 时把对应配置注入进来。
 *
 * @param key 配置子键，默认空字符串表示根。
 */
@Target(AnnotationTarget.FIELD, AnnotationTarget.PROPERTY)
@Retention(AnnotationRetention.RUNTIME)
public annotation class Config(public val key: String = "")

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

/** 配置热重载事件。 */
public data class ConfigReloadEvent(
    public val source: ConfigSource,
    override val timestamp: Long = System.currentTimeMillis(),
) : Event
