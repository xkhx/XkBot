package top.zoyn.xkbot.image

import org.jetbrains.skia.FontStyle
import org.slf4j.LoggerFactory
import top.e404.tavolo.util.FontManager
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 字体注册与默认 family 管理。
 *
 * Tavolo 自身**不打包字体二进制**（默认 family 霞鹜文楷从 `data/font/` 文件加载）。
 * 服务器若无中文字体，渲染中文会出现方块。本类负责把可用字体注册给 [FontManager]，
 * 并设置一个能渲染中文的默认 family，优雅降级：
 *
 * 1. **字体目录**：扫描 [fontDir]（默认 `data/font`）下的 ttf/otf/ttc，全部注册；
 *    取第一个作为默认 family
 * 2. **系统字体**：目录为空时，尝试注册常见中文系统字体（按优先级探测），命中即作默认
 * 3. **兜底**：都没有则保持 Skiko `FontMgr.default`，能渲染什么算什么（拉丁文正常，
 *    中文可能方块）——此时打 warn 提示用户放字体文件
 *
 * 线程安全：[ensureRegistered] 幂等，仅首次真正执行。
 */
public object FontProvider {

    private val logger = LoggerFactory.getLogger(FontProvider::class.java)

    /** 默认扫描的字体目录；可在首次 [ensureRegistered] 前通过 [configure] 覆盖。 */
    public var fontDir: File = File("data/font")
        private set

    /** 注册后确定的默认 family 名；null 表示走 Skiko 默认。 */
    public var defaultFamily: String? = null
        private set

    private val done = AtomicBoolean(false)

    /** 常见中文系统字体候选（按优先级），目录无字体时探测。 */
    private val SYSTEM_CANDIDATES = listOf(
        "Microsoft YaHei",
        "Noto Sans CJK SC",
        "Noto Sans SC",
        "Source Han Sans SC",
        "PingFang SC",
        "WenQuanYi Micro Hei",
        "SimHei",
        "SimSun",
    )

    private val FONT_EXTS = setOf("ttf", "otf", "ttc")

    /** 覆盖字体目录。须在首次 [ensureRegistered] 之前调用，否则无效。 */
    public fun configure(dir: File) {
        if (done.get()) {
            logger.warn("FontProvider 已初始化，configure(dir={}) 被忽略", dir)
            return
        }
        fontDir = dir
    }

    /** 幂等初始化：注册字体并确定默认 family。 */
    public fun ensureRegistered() {
        if (!done.compareAndSet(false, true)) return

        // 1. 扫描字体目录
        val registeredFromDir = registerFromDirectory()
        if (registeredFromDir != null) {
            defaultFamily = registeredFromDir
            FontManager.defaultFamily = registeredFromDir
            logger.info("已从字体目录 {} 注册字体，默认 family={}", fontDir.absolutePath, registeredFromDir)
            return
        }

        // 2. 探测系统中文字体
        val systemFamily = registerFirstAvailableSystemFont()
        if (systemFamily != null) {
            defaultFamily = systemFamily
            FontManager.defaultFamily = systemFamily
            logger.info("字体目录为空，已注册系统字体作为默认 family={}", systemFamily)
            return
        }

        // 3. 兜底：保持 Skiko 默认
        logger.warn(
            "未找到可用字体（目录 {} 为空且无常见中文系统字体）。中文可能渲染为方块。" +
                "建议放置 ttf/otf 字体到该目录，例如霞鹜文楷 LXGWWenKai-Regular.ttf",
            fontDir.absolutePath,
        )
    }

    /** 注册目录下所有字体，返回第一个的注册名作为默认 family；目录无字体返回 null。 */
    private fun registerFromDirectory(): String? {
        if (!fontDir.isDirectory) return null
        val fontFiles = fontDir.listFiles { f ->
            f.isFile && f.extension.lowercase() in FONT_EXTS
        }?.sortedBy { it.name } ?: return null
        if (fontFiles.isEmpty()) return null

        var first: String? = null
        for (file in fontFiles) {
            val name = file.nameWithoutExtension
            runCatching { FontManager.registerFile(name, file) }
                .onSuccess { if (first == null) first = name }
                .onFailure { logger.warn("注册字体文件失败 {}: {}", file.name, it.message) }
        }
        return first
    }

    /** 按候选列表探测系统字体，注册第一个能匹配到的，返回注册名；都没有返回 null。 */
    private fun registerFirstAvailableSystemFont(): String? {
        val available = runCatching { FontManager.systemFamilies() }.getOrDefault(emptyList())
        for (candidate in SYSTEM_CANDIDATES) {
            if (available.any { it.equals(candidate, ignoreCase = true) }) {
                runCatching { FontManager.registerSystem(candidate, candidate, FontStyle.NORMAL) }
                    .onSuccess { return candidate }
                    .onFailure { logger.warn("注册系统字体 {} 失败: {}", candidate, it.message) }
            }
        }
        return null
    }
}
