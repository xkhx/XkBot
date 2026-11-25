package top.zoyn.xkbot.plugin

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.config.Config
import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.config.ConfigSerializer
import top.zoyn.xkbot.api.config.ConfigSource
import top.zoyn.xkbot.api.config.ConfigStore
import top.zoyn.xkbot.api.plugin.XkBotPlugin
import top.zoyn.xkbot.config.ConfigWatchService
import java.nio.file.Files
import java.nio.file.Path
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.full.createInstance
import kotlin.reflect.full.findAnnotation
import kotlin.reflect.full.memberProperties
import kotlin.reflect.jvm.javaField
import kotlin.reflect.jvm.jvmErasure

/**
 * 把 [Config] 注解标注的字段注入插件实例: 
 * - 没有配置文件时，构造默认实例并写盘（HOCON）。
 * - 有配置文件时，按文件加载并注入。
 * - 注册到 [ConfigWatchService]，文件变更后自动写回字段。
 *
 * 字段必须是 `lateinit var` / 普通可变属性，类型必须是 Kotlin 类（带主构造器，最好所有字段
 * 都有默认值，方便首次写盘）。
 */
public object ConfigInjector {

    private val logger = LoggerFactory.getLogger(ConfigInjector::class.java)

    /** [injectWithBindings] 的结果：卸载时要关闭的句柄 + 每个 `@Config` 字段的绑定。 */
    public class Injection(
        public val closeables: List<AutoCloseable>,
        public val bindings: List<PluginConfigBinding>,
    )

    /**
     * @return 插件被禁用时需要 close 的句柄列表（用于撤销监听）。
     */
    public fun inject(
        instance: XkBotPlugin,
        pluginId: String,
        dataDirectory: Path,
        configLoader: ConfigLoader,
        configSerializer: ConfigSerializer,
        watchService: ConfigWatchService,
    ): List<AutoCloseable> =
        injectWithBindings(instance, pluginId, dataDirectory, configLoader, configSerializer, watchService, configStore = null)
            .closeables

    /**
     * 与 [inject] 相同，并额外记录每个成功注入的 `@Config` 字段的类型与文件名（Tier 0 配置表单用）。
     *
     * @param configStore 写回用的插件配置仓库；为 null 时绑定的 `save` 直接用 [configSerializer] 写文件
     */
    public fun injectWithBindings(
        instance: XkBotPlugin,
        pluginId: String,
        dataDirectory: Path,
        configLoader: ConfigLoader,
        configSerializer: ConfigSerializer,
        watchService: ConfigWatchService,
        configStore: ConfigStore?,
    ): Injection {
        val closeables = mutableListOf<AutoCloseable>()
        val bindings = mutableListOf<PluginConfigBinding>()
        Files.createDirectories(dataDirectory)
        val klass = instance::class
        for (prop in klass.memberProperties) {
            // @Config 通常加在 Kotlin property 上，但 AnnotationTarget 也允许 FIELD: 
            // 优先按 property 取，再 fallback 到 javaField。
            val anno = prop.findAnnotation<Config>()
                ?: prop.javaField?.getAnnotation(Config::class.java)
                ?: continue
            if (prop !is KMutableProperty1<*, *>) {
                logger.warn(
                    "插件 {} 字段 {} 标注了 @Config，但属性不可变，跳过注入",
                    pluginId, prop.name,
                )
                continue
            }
            try {
                @Suppress("UNCHECKED_CAST")
                val typedProp = prop as KMutableProperty1<Any, Any?>
                val targetClass = prop.returnType.jvmErasure
                val fileName = if (anno.key.isBlank()) "config.conf" else "${anno.key}.conf"
                val path = dataDirectory.resolve(fileName).toAbsolutePath().normalize()

                if (!Files.exists(path)) {
                    val defaultInstance = try {
                        targetClass.createInstance()
                    } catch (t: Throwable) {
                        logger.warn(
                            "插件 {} 字段 {} 类型 {} 无法创建默认实例（要求所有构造参数有默认值）: {}",
                            pluginId, prop.name, targetClass.qualifiedName, t.message,
                        )
                        continue
                    }
                    val text = configSerializer.render(defaultInstance)
                    Files.writeString(path, text)
                    logger.info("已生成默认配置 {}", path)
                }

                val loaded = configLoader.load(targetClass, ConfigSource.File(path))
                writeProperty(instance, typedProp, loaded)

                closeables += watchService.register(path, targetClass) { newValue ->
                    try {
                        writeProperty(instance, typedProp, newValue)
                    } catch (t: Throwable) {
                        logger.warn(
                            "插件 {} 字段 {} 热重载注入失败: {}",
                            pluginId, prop.name, t.message, t,
                        )
                    }
                }
                logger.debug("插件 {} 字段 {} 已注入并监听 {}", pluginId, prop.name, path)
                bindings += PluginConfigBinding(
                    file = fileName,
                    propertyName = prop.name,
                    type = targetClass,
                    reader = { readProperty(instance, typedProp) },
                    writer = { value ->
                        if (configStore != null) {
                            configStore.save(fileName, value)
                        } else {
                            Files.writeString(path, configSerializer.render(value))
                        }
                        // 立即生效；文件监听随后再注入一次同值并发布 ConfigReloadEvent
                        writeProperty(instance, typedProp, value)
                    },
                )
            } catch (t: Throwable) {
                logger.warn(
                    "插件 {} 字段 {} @Config 注入失败: {}",
                    pluginId, prop.name, t.message, t,
                )
            }
        }
        return Injection(closeables, bindings)
    }

    /** 读取字段当前值：优先 backing field（private / lateinit 未初始化时返回 null 而不是抛错）。 */
    private fun readProperty(instance: XkBotPlugin, prop: KMutableProperty1<Any, Any?>): Any? {
        val field = prop.javaField ?: return runCatching { prop.getter.call(instance) }.getOrNull()
        val original = field.isAccessible
        return try {
            field.isAccessible = true
            field.get(instance)
        } finally {
            field.isAccessible = original
        }
    }

    /**
     * 写入字段: 优先走 backing field（可绕过 private setter / 内部类访问限制），
     * 找不到 field 时退回 setter.call。
     *
     * 反射可见性副作用必须还原，避免 SecurityManager 场景或多线程下其他代码读到
     * `isAccessible=true` 的状态。
     */
    private fun writeProperty(
        instance: XkBotPlugin,
        prop: KMutableProperty1<Any, Any?>,
        value: Any?,
    ) {
        val field = prop.javaField
        if (field != null) {
            val original = field.isAccessible
            try {
                field.isAccessible = true
                field.set(instance, value)
            } finally {
                field.isAccessible = original
            }
            return
        }
        prop.setter.call(instance, value)
    }
}
