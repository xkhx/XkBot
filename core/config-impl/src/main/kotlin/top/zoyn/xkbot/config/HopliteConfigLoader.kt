package top.zoyn.xkbot.config

import com.sksamuel.hoplite.ConfigLoaderBuilder
import com.sksamuel.hoplite.ExperimentalHoplite
import com.sksamuel.hoplite.addPathSource
import com.sksamuel.hoplite.addResourceSource
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.config.ConfigSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.reflect.KClass

private val logger = LoggerFactory.getLogger("top.zoyn.xkbot.config.HopliteConfigLoader")

/**
 * 基于 Hoplite 的 [ConfigLoader] 实现。
 *
 * 当前支持: 
 * - [ConfigSource.File]: 本地 HOCON 文件。
 * - [ConfigSource.Classpath]: classpath 资源（用于内置默认配置）。
 *
 * 热重载与默认值反向生成留待 M3a 二期。
 */
public class HopliteConfigLoader : ConfigLoader {

    @OptIn(ExperimentalHoplite::class)
    override fun <T : Any> load(klass: KClass<T>, source: ConfigSource): T {
        val builder = ConfigLoaderBuilder.default()
            .withExplicitSealedTypes()
        when (source) {
            is ConfigSource.File -> builder.addPathSource(source.path, optional = false, allowEmpty = false)
            is ConfigSource.Classpath -> builder.addResourceSource(source.resource, optional = false)
        }
        return builder.build().loadConfigOrThrow(klass, emptyList())
    }
}

/**
 * 加载主配置 [XkBotConfig]。
 *
 * 行为: 
 * - 若 [external] 不存在: 把 classpath 内嵌的 `/application.conf` 复制到 [external]，便于用户后续改配置。
 * - 然后从 [external] 加载（同时让 classpath 默认值兜底缺省字段）。
 *
 * 注意: 复制需要 [external] 不为 null；当 [external] 为 null 时直接走 classpath。
 */
@OptIn(ExperimentalHoplite::class)
public fun loadXkBotConfig(external: Path?): XkBotConfig {
    if (external != null && !Files.exists(external)) {
        materializeDefaultConfig(external)
    }

    val builder = ConfigLoaderBuilder.default()
        .withExplicitSealedTypes()
    if (external != null && Files.exists(external)) {
        builder.addPathSource(external, optional = false, allowEmpty = false)
    }
    builder.addResourceSource("/application.conf", optional = true)
    // 配置文件按 PLAN 第 7 节示例顶层用 `xkbot { ... }` 包了一层；
    // 这里指定 prefix 让 Hoplite 从该子节点开始映射到 XkBotConfig。
    return builder.build().loadConfigOrThrow(XkBotConfig::class, emptyList(), "xkbot")
}

/**
 * 把 classpath 内嵌的默认 `application.conf` 物化到外部 [target] 路径。
 *
 * 如果 classpath 没有内嵌默认配置（理论不应发生），仅打日志后返回，让上层继续按缺省加载。
 */
internal fun materializeDefaultConfig(target: Path) {
    val resource = "/application.conf"
    val stream = HopliteConfigLoaderClass.getResourceAsStream(resource)
    if (stream == null) {
        logger.warn("classpath 缺少 {}，无法生成默认 {}", resource, target)
        return
    }
    stream.use { input ->
        val parent = target.toAbsolutePath().parent
        if (parent != null) Files.createDirectories(parent)
        Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING)
    }
    logger.info("已生成默认配置: {}（首次启动）", target.toAbsolutePath())
}

/** 用一个稳定的类引用获取 ClassLoader / Resource，避免在 top-level 函数里写 `object {}.javaClass`。 */
private val HopliteConfigLoaderClass: Class<*> = HopliteConfigLoader::class.java
