package top.zoyn.xkbot.config

import com.typesafe.config.Config
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigResolveOptions
import com.typesafe.config.ConfigSyntax
import com.typesafe.config.ConfigValue
import org.slf4j.LoggerFactory
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/**
 * 配置 schema 升级辅助：
 *
 * 1. 把内置 classpath `/application.conf`（"权威默认配置"）原文写到 [Path] 指向的 `reference.conf`。
 *    这样用户随时能 `diff config.conf data/reference.conf` 对照最新模板，注释也保留。
 * 2. 对比"内置全键集合 vs 用户文件全键集合"，把用户 `config.conf` 缺失的键以 `WARN` 列出，
 *    并附上内置默认值，便于用户手动补全。框架运行不受影响——Hoplite 加载时
 *    classpath 的 `/application.conf` 仍是 fallback，缺失字段会用代码层默认值兜底。
 *
 * 设计取向：**只读 + 只警告，不动用户文件**。HOCON 没有可靠的 round-trip 写（写回会丢注释、
 * 丢 `${?ENV}` 占位、丢原始格式），而且自动覆盖用户改过的值是更糟的灾难，所以我们
 * 只生成参考文件 + 提示，让用户决定是否补上。
 *
 * 解析 HOCON 时强制 `allowUnresolved = true`：`access-token = ${?ONEBOT_TOKEN}` 这类
 * 可选占位在缺环境变量时不会抛错；`include` 之类用不到。
 */
public object ConfigDiffReporter {

    private val logger = LoggerFactory.getLogger(ConfigDiffReporter::class.java)

    /**
     * 内置默认配置在 classpath 里的位置。打包后由 `app/src/main/resources/application.conf` 提供。
     */
    public const val BUILTIN_RESOURCE: String = "/application.conf"

    /**
     * 入口：用户启动时调一次。会写 [referenceTarget]、并对 [userConfigPath] 做缺键报告。
     *
     * 任一步骤失败仅记日志，不抛异常——配置升级辅助是锦上添花，不应阻断启动。
     *
     * @param userConfigPath 用户 `config.conf` 路径（可不存在；不存在不警告，由 [loadXkBotConfig] 走"首次复制"路径）
     * @param referenceTarget 参考文件输出路径，建议传 `data/reference.conf`
     */
    public fun runStartupCheck(userConfigPath: Path, referenceTarget: Path) {
        val builtinText = loadBuiltinText() ?: run {
            logger.debug("classpath 缺少 {}，跳过 reference.conf 与 schema diff", BUILTIN_RESOURCE)
            return
        }
        runCatching { writeReferenceFile(builtinText, referenceTarget) }
            .onFailure { logger.debug("写 reference.conf 失败 {}: {}", referenceTarget, it.message) }

        if (!Files.exists(userConfigPath)) {
            // 文件不存在意味着首次启动，loadXkBotConfig 会刚刚复制过默认配置，没有缺键问题
            return
        }

        runCatching { reportMissingKeys(builtinText, userConfigPath) }
            .onFailure { logger.debug("schema diff 失败: {}", it.message) }
    }

    /**
     * 仅做对比并返回缺失键列表，不打日志。便于测试与未来 `/config diff` 命令复用。
     *
     * @return 缺失的叶子键路径 → 内置默认值（rendered 后的字面量，便于直接展示给用户）。
     */
    public fun computeMissingKeys(builtinText: String, userConfigPath: Path): Map<String, String> {
        val builtin = parse(builtinText, originDescription = "builtin application.conf")
        val user = parse(
            text = Files.readString(userConfigPath, StandardCharsets.UTF_8),
            originDescription = userConfigPath.toString(),
        )
        return diffMissing(builtin, user)
    }

    // ---------------------------------------------------------------------
    // 内部
    // ---------------------------------------------------------------------

    private fun loadBuiltinText(): String? {
        val cls = ConfigDiffReporter::class.java
        val stream = cls.getResourceAsStream(BUILTIN_RESOURCE) ?: return null
        return stream.use {
            InputStreamReader(it, StandardCharsets.UTF_8).readText()
        }
    }

    private fun writeReferenceFile(text: String, target: Path) {
        val parent = target.toAbsolutePath().parent
        if (parent != null) Files.createDirectories(parent)
        // 顶部加一行说明，让用户知道这是自动生成的、不要去手改
        val content = buildString {
            append("# ============================================================\n")
            append("# 这是 XkBot 当前版本内置的【权威默认配置】快照，每次启动自动覆盖。\n")
            append("# 不要修改本文件，要改请改你自己的 config.conf。\n")
            append("# 用途：diff config.conf data/reference.conf  即可看出版本差异。\n")
            append("# ============================================================\n\n")
            append(text)
            if (!text.endsWith("\n")) append('\n')
        }
        Files.writeString(
            target,
            content,
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        )
        logger.debug("已写入参考配置 {}", target.toAbsolutePath())
    }

    private fun reportMissingKeys(builtinText: String, userConfigPath: Path) {
        val missing = computeMissingKeys(builtinText, userConfigPath)
        if (missing.isEmpty()) {
            logger.debug("config.conf schema 与内置一致，无缺失键")
            return
        }
        // 按路径自然序输出，便于阅读
        val sorted = missing.toSortedMap()
        // 单条 warn 太长不利于排查，但分散打又会被日志格式淹没，折中：一条 warn + 多行
        val sb = StringBuilder()
        sb.append("config.conf 比当前版本内置默认少 ").append(sorted.size).append(" 项配置（已用代码默认值兜底）：\n")
        for ((path, value) in sorted) {
            sb.append("  - ").append(path).append("  =  ").append(value).append('\n')
        }
        sb.append("最新模板已写入 data/reference.conf，可对照补全。")
        logger.warn(sb.toString())
    }

    private fun parse(text: String, originDescription: String): Config {
        val opts = ConfigParseOptions.defaults()
            .setSyntax(ConfigSyntax.CONF)
            .setOriginDescription(originDescription)
        return ConfigFactory.parseString(text, opts)
            // ${?ENV} 缺环境变量时不抛错（仅做 schema diff，不需要真实值）
            .resolve(ConfigResolveOptions.defaults().setAllowUnresolved(true))
    }

    /**
     * 在 `xkbot.*` 子树下做叶子键路径对比。
     *
     * 内置存在但用户没有的键 → 缺失。叶子级判断依赖 typesafe-config 的 `entrySet`（仅返回叶子节点）。
     * 用户文件多出的"自定义键"（如 `xkbot.cooldowns."admin-ops".window`）不会触发警告——
     * 我们只检查内置 → 用户方向。
     *
     * `xkbot.cooldowns.*` 是 `Map<String, ...>`，内置示例里全部被注释，所以 builtin 的 entrySet
     * 不会带具体规则名，不会误报"用户没声明 admin-ops"。
     */
    private fun diffMissing(builtin: Config, user: Config): Map<String, String> {
        val builtinRoot = if (builtin.hasPath("xkbot")) builtin.getConfig("xkbot") else builtin
        val userRoot = if (user.hasPath("xkbot")) user.getConfig("xkbot") else user

        val out = LinkedHashMap<String, String>()
        for (entry in builtinRoot.entrySet().sortedBy { it.key }) {
            val path = entry.key
            if (!userRoot.hasPath(path)) {
                out[fullPath(path)] = renderValue(entry.value)
            }
        }
        return out
    }

    private fun fullPath(relative: String): String = "xkbot.$relative"

    private fun renderValue(value: ConfigValue): String {
        // unwrapped 走 toString 比 render() 紧凑，且不带 origin 注释
        return when (val raw = value.unwrapped()) {
            null -> "null"
            is String -> "\"$raw\""
            else -> raw.toString()
        }
    }
}
