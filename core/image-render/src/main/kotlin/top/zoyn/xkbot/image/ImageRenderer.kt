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

    override fun close() {
        renderExecutor.shutdown()
    }
}
