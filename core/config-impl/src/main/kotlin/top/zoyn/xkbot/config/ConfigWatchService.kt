package top.zoyn.xkbot.config

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.config.ConfigReloadEvent
import top.zoyn.xkbot.api.config.ConfigSource
import top.zoyn.xkbot.api.event.EventBus
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.reflect.KClass

/**
 * 配置文件热重载监听服务。
 *
 * 设计: 
 * - 内部持有一个 NIO [WatchService]，按目录粒度注册（同一目录只注册一次）。
 * - 单个守护线程从 WatchService take 事件，按文件名路由到 [register] 进来的条目。
 * - 命中条目后用 `scope.launch` 启动 debounce 协程（默认 200ms），避免编辑器多次写盘导致重复加载。
 * - debounce 完成后调 [ConfigLoader.load] 拿到新对象 → 调 sink 回写到字段 → 发 [ConfigReloadEvent]。
 *
 * 局限: 
 * - macOS / 部分文件系统下 NIO `WatchService` 退化为 polling（10s 量级），属于 JDK 已知限制。
 * - 不会去理 `ENTRY_DELETE`: 删除文件时不主动 reset 字段，留给用户决定。
 */
public class ConfigWatchService(
    private val scope: CoroutineScope,
    private val eventBus: EventBus,
    private val configLoader: ConfigLoader,
    private val debounceMillis: Long = 200L,
) : AutoCloseable {

    private val logger = LoggerFactory.getLogger(ConfigWatchService::class.java)

    private val watchService: WatchService = FileSystems.getDefault().newWatchService()
    private val watchedDirs = ConcurrentHashMap<Path, WatchKey>()
    private val entries = ConcurrentHashMap<Path, MutableList<Entry>>()
    private val pendingReloads = ConcurrentHashMap<Path, Job>()
    private val running = AtomicBoolean(false)
    private var worker: Thread? = null

    /** 注册一个监听条目；返回的句柄 close 后该条目不再触发回调（其它条目不受影响）。 */
    public fun register(path: Path, klass: KClass<*>, sink: (Any) -> Unit): AutoCloseable {
        val abs = path.toAbsolutePath().normalize()
        val parent = abs.parent ?: error("配置路径必须包含父目录: $path")
        Files.createDirectories(parent)
        watchedDirs.computeIfAbsent(parent) { p ->
            p.register(
                watchService,
                StandardWatchEventKinds.ENTRY_MODIFY,
                StandardWatchEventKinds.ENTRY_CREATE,
            )
        }
        val entry = Entry(abs, klass, sink)
        entries.compute(abs) { _, list -> (list ?: mutableListOf()).also { it += entry } }
        return AutoCloseable {
            entries.compute(abs) { _, list ->
                val updated = list?.also { it -= entry }
                if (updated.isNullOrEmpty()) null else updated
            }
        }
    }

    /** 启动后台守护线程，幂等: 重复调用安全。 */
    public fun start() {
        if (!running.compareAndSet(false, true)) return
        worker = Thread(::runLoop, "xkbot-config-watch").also {
            it.isDaemon = true
            it.start()
        }
    }

    private fun runLoop() {
        while (running.get()) {
            val key = try {
                watchService.take()
            } catch (_: ClosedWatchServiceException) {
                return
            } catch (_: InterruptedException) {
                return
            }
            val parent = watchedDirs.entries.firstOrNull { it.value == key }?.key
            try {
                for (event in key.pollEvents()) {
                    if (event.kind() == StandardWatchEventKinds.OVERFLOW) continue
                    val ctx = event.context() as? Path ?: continue
                    val full = parent?.resolve(ctx)?.toAbsolutePath()?.normalize() ?: continue
                    if (entries[full] != null) scheduleReload(full)
                }
            } finally {
                if (!key.reset()) watchedDirs.entries.removeIf { it.value == key }
            }
        }
    }

    private fun scheduleReload(path: Path) {
        val job = scope.launch(Dispatchers.IO) {
            delay(debounceMillis)
            val current = entries[path]?.toList().orEmpty()
            if (current.isEmpty()) return@launch
            if (!Files.exists(path)) {
                logger.debug("配置文件不存在，跳过热重载: {}", path)
                return@launch
            }
            for (entry in current) {
                try {
                    @Suppress("UNCHECKED_CAST")
                    val klass = entry.klass as KClass<Any>
                    val loaded = configLoader.load(klass, ConfigSource.File(path))
                    entry.sink(loaded)
                    eventBus.publish(ConfigReloadEvent(ConfigSource.File(path)))
                    logger.info("配置热重载完成: {}", path)
                } catch (t: Throwable) {
                    logger.warn("配置热重载失败 path={} 原因={}", path, t.message, t)
                }
            }
            pendingReloads.remove(path)
        }
        pendingReloads.put(path, job)?.cancel()
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) {
            // 没启动也要把 watchService 关掉，避免 fd 泄漏
            try { watchService.close() } catch (_: Throwable) { /* ignore */ }
            return
        }
        try { watchService.close() } catch (_: Throwable) { /* ignore */ }
        worker?.interrupt()
        pendingReloads.values.forEach { it.cancel() }
        pendingReloads.clear()
        entries.clear()
        watchedDirs.clear()
    }

    private data class Entry(
        val path: Path,
        val klass: KClass<*>,
        val sink: (Any) -> Unit,
    )
}
