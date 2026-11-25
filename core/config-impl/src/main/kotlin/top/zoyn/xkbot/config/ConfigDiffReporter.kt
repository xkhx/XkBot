package top.zoyn.xkbot.config

import com.typesafe.config.Config
import com.typesafe.config.ConfigFactory
import com.typesafe.config.ConfigParseOptions
import com.typesafe.config.ConfigRenderOptions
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
 *    并**追加到用户文件末尾**（[appendMissingKeys]），让新版本新增的配置项自动出现在用户配置里。
 *    可用 `-Dxkbot.config.autoAppend=false` 或环境变量 `XKBOT_CONFIG_AUTO_APPEND=false` 关闭追加。
 *
 * 设计取向：**只追加，绝不重写**。HOCON 没有可靠的 round-trip 写（重写会丢注释、丢 `${?ENV}` 占位、
 * 丢原始格式），自动覆盖用户改过的值更是灾难。所以：原有内容按字节保留、只在文件末尾追加一段
 * 带说明注释的缺失项；已有键一律不动，用户改过的值不会被框架改回去。
 * 追加是幂等的——下次启动这些键已存在，不会再写第二遍。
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

        if (!appendEnabled()) return
        runCatching { appendMissingKeys(userConfigPath, builtinText) }
            .onSuccess { appended ->
                if (appended.isNotEmpty()) {
                    logger.info(
                        "已把 {} 项新配置追加到 {} 末尾（不覆盖任何已有内容，可按需修改）",
                        appended.size, userConfigPath.toAbsolutePath(),
                    )
                }
            }
            .onFailure { logger.warn("追加缺失配置失败（不影响启动）：{}", it.message) }
    }

    /** 自动追加开关：`-Dxkbot.config.autoAppend=false` 或环境变量 `XKBOT_CONFIG_AUTO_APPEND=false` 可关闭。 */
    private fun appendEnabled(): Boolean {
        val fromProperty = System.getProperty("xkbot.config.autoAppend")
        val fromEnv = System.getenv("XKBOT_CONFIG_AUTO_APPEND")
        return (fromProperty ?: fromEnv)?.trim()?.lowercase() != "false"
    }

    /**
     * 把 [userConfigPath] 里缺失的配置项**追加**到文件末尾，返回追加的键路径。
     *
     * 只追加、不重写：文件原有内容（含注释、`${?ENV}` 占位、自定义缩进）按字节保留，
     * 因此不存在 round-trip 丢信息的问题，也不会覆盖用户改过的值。
     * 无法解析出具体值的键（如未解析的 `${?ENV}`）跳过，避免把占位符写成字面量。
     *
     * 幂等：追加过的键下次启动会被识别为"已存在"，不会重复写入。
     */
    public fun appendMissingKeys(userConfigPath: Path, builtinText: String): List<String> {
        if (!Files.exists(userConfigPath)) return emptyList()
        val builtin = parse(builtinText, originDescription = "builtin application.conf")
        val originalText = Files.readString(userConfigPath, StandardCharsets.UTF_8)
        val user = parse(originalText, originDescription = userConfigPath.toString())
        val missing = diffMissing(builtin, user)
        if (missing.isEmpty()) return emptyList()

        val lines = StringBuilder()
        val appended = mutableListOf<String>()
        for ((path, value) in missing.toSortedMap()) {
            // 值解析失败（未解析的 ${?ENV} 等）就跳过，宁可少写一项也不写坏字面量
            val rendered = runCatching { value.render(ConfigRenderOptions.concise()) }.getOrNull() ?: continue
            lines.append(path).append(" = ").append(rendered).append('\n')
            appended += path
        }
        if (appended.isEmpty()) return emptyList()

        val block = buildString {
            append('\n')
            if (!originalText.endsWith("\n")) append('\n')
            append("# ============================================================\n")
            append("# 以下 ").append(appended.size)
            append(" 项配置由框架自动追加（此前缺失，运行时一直用代码默认值兜底）。\n")
            append("# 本段只追加一次，不会覆盖你已写的任何内容；可按需修改或删除。\n")
            append("# ============================================================\n")
            append(lines)
        }
        // 整文件写回 = 原文（字节级保留）+ 追加段
        Files.writeString(
            userConfigPath,
            originalText + block,
            StandardCharsets.UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        )
        return appended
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
        return diffMissing(builtin, user).mapValues { (_, value) -> renderValue(value) }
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
        sb.append("最新模板已写入 data/reference.conf；缺失项会被自动追加到 config.conf 末尾（见文件末段注释）。")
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
    private fun diffMissing(builtin: Config, user: Config): Map<String, ConfigValue> {
        val builtinRoot = if (builtin.hasPath("xkbot")) builtin.getConfig("xkbot") else builtin
        val userRoot = if (user.hasPath("xkbot")) user.getConfig("xkbot") else user

        val out = LinkedHashMap<String, ConfigValue>()
        for (entry in builtinRoot.entrySet().sortedBy { it.key }) {
            val path = entry.key
            if (!userRoot.hasPath(path)) {
                out[fullPath(path)] = entry.value
            }
        }
        return out
    }

    private fun fullPath(relative: String): String = "xkbot.$relative"

    /**
     * 渲染成可直接粘进 HOCON 的字面量。
     *
     * 用 typesafe-config 自己的 render（JSON 是 HOCON 的子集），这样字符串转义、列表、对象都正确；
     * 未解析的 `${?ENV}` 占位会抛 `NotResolved`，由调用方决定是跳过还是标注。
     */
    private fun renderValue(value: ConfigValue): String =
        runCatching { value.render(ConfigRenderOptions.concise()) }.getOrDefault("<无法解析的值>")
}
