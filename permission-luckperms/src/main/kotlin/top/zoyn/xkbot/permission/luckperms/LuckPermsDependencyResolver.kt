package top.zoyn.xkbot.permission.luckperms

import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 用 LuckPerms 自带 `DependencyManagerImpl(Path, Executor)` 备用构造器把 LP 运行时
 * 全部传递依赖（Adventure / OkHttp / event-api / Caffeine / byte-buddy / Configurate /
 * SnakeYaml 等）下载到 [cacheDirectory]。
 *
 * 设计: 
 * - 调用方需保证 framework-CL 上能看到 `me.lucko.luckperms.common.dependencies.*`
 *   （由 :permission-luckperms 模块的 implementation/testImplementation 满足）。
 * - `classPathAppender = null`: 下载结果只落盘，不污染任何 ClassLoader。lp-CL 的 URL
 *   集合由 [LuckPermsRuntime.attach] 之后从 [resolve] 返回值构造。
 * - 范围: `Dependency.values()` 全集（与 LP standalone preloader 一致），最终用
 *   `DependencyRegistry.shouldAutoLoad` 过滤掉 ASM / H2 / SQLite 等隔离 dep；这些只在
 *   LP 内部 IsolatedClassLoader 用，不该出现在我们的 lp-CL。
 *
 * 反射目标可见性（LP v5.5）: 
 * - `DependencyManagerImpl(Path, Executor)`: public 构造器。
 * - `loaded` / `registry` 字段: private final → 用 `getDeclaredField + setAccessible`。
 * - `RelocationHandler.DEPENDENCIES`: public static final Set。
 * - `Dependency.values()`: enum 自动方法。
 * - `registry.shouldAutoLoad(Dependency)`: public method。
 *
 * 阶段 6b-2-A: 仅做依赖下载与 URL 收集；不实例化 `BotLuckPermsPlugin`，不调
 * `plugin.load / enable`。
 *
 * 日志归口: 本类所有日志走 `LuckPerms.Dependency` 专用 logger（不再接受外部注入），
 * 由 logback 配置统一分流到 `logs/luckperms.log`，与框架主日志解耦。
 */
internal class LuckPermsDependencyResolver(
    private val cacheDirectory: Path,
) {

    private val logger = LoggerFactory.getLogger("LuckPerms.Dependency")

    /**
     * 单条已解析依赖。[name] 取自 LP `Dependency.name()` 枚举值（如 `OKHTTP`、`ADVENTURE`），
     * 稳定可用于断言。
     */
    data class ResolvedDependency(val name: String, val path: Path)

    /**
     * 触发下载（已缓存的 jar 跳过），返回筛掉 `shouldAutoLoad=false` 后的列表。
     *
     * @throws java.lang.reflect.InvocationTargetException 反射执行 loadDependencies 失败
     *   （内部包裹 LP `DependencyDownloadException`）。
     * @throws ClassNotFoundException framework-CL 上找不到 LP common 类。
     */
    fun resolve(): List<ResolvedDependency> {
        Files.createDirectories(cacheDirectory)

        // 不用 ForkJoinPool.commonPool(): LP DependencyManager 内部 CountDownLatch 阻塞
        // 期可能拖慢 Gradle test。专用 daemon 线程池，调用结束 shutdown。
        val executor: Executor = Executors.newFixedThreadPool(8) { r ->
            Thread(r, "lp-dep-resolver").apply { isDaemon = true }
        }

        // LP DependencyManagerImpl 内部不打任何下载日志（备用构造器没有 PluginLogger），
        // 整段 30-90s 静默会让用户以为卡死。起一个守护线程每 1s 扫 cacheDirectory，
        // 发现新增 jar 就逐个打日志（类似 LP-Mirai 的 "Downloading dependency: XXX" 效果）。
        val progressActive = AtomicBoolean(true)
        val progressScheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "lp-dep-progress").apply { isDaemon = true }
        }
        val knownFiles = mutableSetOf<String>()
        // 先记录已有缓存（非首次启动时 cacheDirectory 里已有 jar）
        runCatching {
            Files.list(cacheDirectory).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".jar") }
                    .forEach { knownFiles.add(it.fileName.toString()) }
            }
        }
        val startNanos = System.nanoTime()
        progressScheduler.scheduleAtFixedRate({
            if (!progressActive.get()) return@scheduleAtFixedRate
            runCatching {
                Files.list(cacheDirectory).use { stream ->
                    stream.filter { it.fileName.toString().endsWith(".jar") }
                        .forEach { path ->
                            val name = path.fileName.toString()
                            if (knownFiles.add(name)) {
                                logger.info("Downloaded: {}", name)
                            }
                        }
                }
            }
        }, 500, 500, TimeUnit.MILLISECONDS)

        try {
            val depManagerCls = Class.forName(
                "me.lucko.luckperms.common.dependencies.DependencyManagerImpl"
            )
            val ctor = depManagerCls.getDeclaredConstructor(Path::class.java, Executor::class.java)
            val dm = ctor.newInstance(cacheDirectory, executor)
            val loadDependencies = depManagerCls.getMethod("loadDependencies", Set::class.java)

            // 1) 先加载 RelocationHandler.DEPENDENCIES（必须先存在以便后续 remap）
            val relocationHandlerCls = Class.forName(
                "me.lucko.luckperms.common.dependencies.relocation.RelocationHandler"
            )
            val relocationDeps = relocationHandlerCls.getField("DEPENDENCIES").get(null) as Set<*>
            logger.info("LuckPerms 依赖第一阶段: 解析 {} 个 relocation 依赖", relocationDeps.size)
            loadDependencies.invoke(dm, relocationDeps)

            // 2) 全量加载（standalone preloader 同款做法）
            val depCls = Class.forName("me.lucko.luckperms.common.dependencies.Dependency")
            val allDeps = (depCls.getMethod("values").invoke(null) as Array<*>).toSet()
            logger.info("LuckPerms 依赖第二阶段: 解析 {} 个完整依赖（含 storage / messaging 驱动）", allDeps.size)
            loadDependencies.invoke(dm, allDeps)

            // 3) 反射读 loaded private 字段；这里 path 是 *-remapped.jar
            val loadedField = depManagerCls.getDeclaredField("loaded").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val loaded = loadedField.get(dm) as Map<Any, Path>

            // 4) 过滤 shouldAutoLoad=false（ASM 等隔离 dep 不进 lp-CL）
            val registryField = depManagerCls.getDeclaredField("registry").apply { isAccessible = true }
            val registry = registryField.get(dm)
            val shouldAutoLoad = registry.javaClass.getMethod("shouldAutoLoad", depCls)

            // 5) 把 path 从 *-remapped.jar 翻回原版 jar: 调 Dependency.getFileName(null)
            //    LP standalone 通过 shadowJar 在 build 时统一 relocate 字节码，但我们用
            //    publishToMavenLocal 拿到的 LP common.jar 是原始字节码（引用未 relocated 的
            //    okhttp3.OkHttpClient 等），因此 lp-CL 必须用原版 jar，relocated jar 无法满足。
            val getFileName = depCls.getMethod("getFileName", String::class.java)

            return loaded.entries
                .filter { (dep, _) -> shouldAutoLoad.invoke(registry, dep) as Boolean }
                .map { (dep, _) ->
                    val depName = dep::class.java.getMethod("name").invoke(dep) as String
                    val originalFileName = getFileName.invoke(dep, null as String?) as String
                    val originalPath = cacheDirectory.resolve(originalFileName)
                    if (!Files.exists(originalPath)) {
                        error(
                            "原版依赖 jar 缺失: $originalPath。LP DependencyManager 应该在 remap 之前先下载原版；请清空 ${cacheDirectory.toAbsolutePath()} 后重试。"
                        )
                    }
                    ResolvedDependency(name = depName, path = originalPath)
                }.also { resolved ->
                    val totalSec = (System.nanoTime() - startNanos) / 1_000_000_000
                    logger.info(
                        "LuckPerms 依赖下载完成: {} 个 auto-load dep（耗时 {}s，cacheDir={}）",
                        resolved.size, totalSec, cacheDirectory.toAbsolutePath(),
                    )
                }
        } finally {
            progressActive.set(false)
            progressScheduler.shutdown()
            (executor as? java.util.concurrent.ExecutorService)?.shutdown()
        }
    }
}
