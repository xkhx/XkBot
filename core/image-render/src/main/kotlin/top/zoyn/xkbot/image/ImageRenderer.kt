package top.zoyn.xkbot.image

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.message.MessageSegment
import top.e404.tavolo.draw.compose.Composable
import top.e404.tavolo.draw.compose.render
import org.jetbrains.skia.Color as SkiaColor
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 基于 Tavolo（Skiko / Skia）的图片渲染器。
 *
 * 职责：
 * - 用 Compose 风格 DSL 渲染图片 → PNG 字节
 * - 把渲染结果写到本地输出目录，返回可直接发送的 [MessageSegment.Image]
 *   （file 为本地绝对路径；适用于 bot 与 OneBot 实现同机部署，免去 base64 编解码开销）
 * - 单线程串行调度渲染：Skia 的 Surface / Canvas 非线程安全，且渲染是 CPU 密集，
 *   放到专用单线程 dispatcher，避免并发渲染互相踩内存、也避免占满协程公共线程池
 *
 * Headless：Skiko 走 AWT toolkit，无显示环境必须 `-Djava.awt.headless=true`。
 * 本类在初始化时强制设置该属性（在任何 AWT 类加载前生效）。
 *
 * 字体：默认通过 [FontProvider] 注册随包字体，保证服务器无系统中文字体时也能渲染中文。
 *
 * @param outputDir 渲染产物输出目录；不存在时自动创建
 */
public class ImageRenderer(
    private val outputDir: Path,
) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(ImageRenderer::class.java)

    // 单线程渲染：守护线程，命名便于诊断；Skia 非线程安全，串行化是最稳的选择
    private val renderExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "xkbot-image-render").apply { isDaemon = true }
    }
    private val renderDispatcher: CoroutineDispatcher = renderExecutor.asCoroutineDispatcher()

    // 文件名去重计数，避免同毫秒多次渲染撞名
    private val seq = AtomicLong(0)

    init {
        // 必须在任何 AWT / Skiko 类加载前设置；ImageRenderer 实例化通常发生在插件 enable 阶段，早于首次渲染
        if (System.getProperty("java.awt.headless") == null) {
            System.setProperty("java.awt.headless", "true")
        }
        Files.createDirectories(outputDir)
        // 触发字体初始化（幂等）
        FontProvider.ensureRegistered()
        logger.info("ImageRenderer 初始化完成，输出目录={}", outputDir.toAbsolutePath())
    }

    /**
     * 渲染 Compose DSL 为 PNG 字节。挂起函数，实际渲染在专用单线程上执行。
     *
     * @param backgroundColor 背景色（Skia ARGB int），默认透明
     */
    public suspend fun renderToPng(
        backgroundColor: Int = SkiaColor.TRANSPARENT,
        content: Composable,
    ): ByteArray = withContext(renderDispatcher) {
        val image: Image = render(backgroundColor, content = content)
        try {
            val data = image.encodeToData(EncodedImageFormat.PNG)
                ?: error("PNG 编码失败")
            try {
                data.bytes
            } finally {
                data.close()
            }
        } finally {
            image.close()
        }
    }

    /**
     * 渲染 Compose DSL 并写入本地文件，返回可直接发送的 [MessageSegment.Image]。
     *
     * file 字段是输出文件的**绝对路径**；bot 与 OneBot 实现同机时，OneBot 端可直接读取该文件。
     *
     * @param namePrefix 文件名前缀，便于诊断（如 "menu" / "status"）
     */
    public suspend fun renderToImageSegment(
        namePrefix: String = "img",
        backgroundColor: Int = SkiaColor.TRANSPARENT,
        content: Composable,
    ): MessageSegment.Image {
        val png = renderToPng(backgroundColor, content)
        val fileName = "${namePrefix}-${System.currentTimeMillis()}-${seq.incrementAndGet()}.png"
        val target = outputDir.resolve(fileName).toAbsolutePath()
        withContext(renderDispatcher) {
            Files.write(target, png)
        }
        logger.debug("渲染产物已写入 {}（{} 字节）", target, png.size)
        return MessageSegment.Image(file = target.toString())
    }

    /**
     * 按内容缓存键渲染：文件名由 [cacheKey] 的 SHA-256 决定。
     *
     * 适合**输入相同则结果相同**的场景（命令菜单、固定模板卡片等）：
     * - 同 [cacheKey] 对应的文件已存在 → 直接复用，**不重新渲染、不新建文件**
     * - [cacheKey] 变化（如菜单内容 / 权限变了）→ 落到新文件名
     *
     * 由此天然去重 + 防止输出目录无限堆积。**不适合**每次结果都不同的场景
     * （如 AI 绘图），那种请用 [renderToImageSegment]。
     *
     * [cacheKey] 由调用方保证能完整代表渲染输入（标题 + 数据 + 主题等拼成的字符串）。
     *
     * [keepOnlyLatest]=true 时，生成新图（未命中缓存）后会**删除同 [namePrefix] 前缀下
     * 其它所有 .png**，每个逻辑菜单永远只保留最新一张。命中缓存时不触发清理。
     * 想让"每个菜单各一张"的场景：[namePrefix] 必须能区分不同逻辑菜单
     * （如 `menu`、`menu-tree-help`、`menu-tree-draw`），否则会互删。
     *
     * @param namePrefix 文件名前缀，便于诊断 + 同前缀清理
     * @param cacheKey 代表渲染内容的稳定字符串
     * @param keepOnlyLatest 是否清理同 prefix 下旧文件（菜单类推荐 true）
     */
    public suspend fun renderToImageSegmentCached(
        namePrefix: String = "img",
        cacheKey: String,
        backgroundColor: Int = SkiaColor.TRANSPARENT,
        keepOnlyLatest: Boolean = false,
        content: Composable,
    ): MessageSegment.Image {
        val hash = sha256Hex(cacheKey)
        val target = outputDir.resolve("${namePrefix}-${hash}.png").toAbsolutePath()
        // 命中缓存：文件已在 → 直接复用，不重新渲染、不动其它文件
        if (withContext(renderDispatcher) { Files.exists(target) }) {
            logger.debug("命中渲染缓存 {}", target)
            return MessageSegment.Image(file = target.toString())
        }
        val png = renderToPng(backgroundColor, content)
        withContext(renderDispatcher) {
            // 原子写：先写临时文件再 move，避免并发渲染读到半截文件
            val tmp = outputDir.resolve("${namePrefix}-${hash}.png.tmp")
            Files.write(tmp, png)
            runCatching {
                Files.move(tmp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            }.onFailure {
                // 某些文件系统不支持 ATOMIC_MOVE，退化为普通替换
                Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
            // 清理同 prefix 下旧文件（保留刚写完的 target）
            if (keepOnlyLatest) {
                cleanupOldVersions(namePrefix, target)
            }
        }
        logger.debug("渲染产物已写入（缓存键）{}（{} 字节）", target, png.size)
        return MessageSegment.Image(file = target.toString())
    }

    /**
     * 删除 [outputDir] 下所有 `<namePrefix>-*.png` 文件，但保留 [keep] 自身。
     *
     * 用于「每个逻辑菜单只保留最新一张」语义。删除失败不抛错，只 debug 日志——
     * 个别文件被占用 / 权限问题不应影响渲染主流程。
     */
    private fun cleanupOldVersions(namePrefix: String, keep: Path) {
        val keepFileName = keep.fileName.toString()
        runCatching {
            Files.list(outputDir).use { paths ->
                paths.filter { p ->
                    val name = p.fileName.toString()
                    name.startsWith("${namePrefix}-") &&
                        name.endsWith(".png") &&
                        name != keepFileName
                }.forEach { stale ->
                    runCatching { Files.deleteIfExists(stale) }
                        .onFailure { logger.debug("清理旧菜单图失败 {}: {}", stale, it.message) }
                }
            }
        }.onFailure { logger.debug("枚举旧菜单图失败: {}", it.message) }
    }

    private fun sha256Hex(input: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
        return buildString(bytes.size * 2) {
            for (b in bytes) append("%02x".format(b))
        }
    }

    override fun close() {
        renderExecutor.shutdown()
    }
}
