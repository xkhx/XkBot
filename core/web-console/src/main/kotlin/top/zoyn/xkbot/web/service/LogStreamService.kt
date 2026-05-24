package top.zoyn.xkbot.web.service

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentLinkedDeque

/**
 * 单条日志事件。
 *
 * 同时用作 WebSocket 推送负载（`@Serializable`）和内存环形缓冲条目。
 */
@Serializable
public data class LogEvent(
    val time: String,
    val level: String,
    val logger: String,
    val message: String,
    val thread: String = "",
)

/**
 * 内存日志收集 + 实时分发服务。
 *
 * 单例供 [MemoryLogAppender] 与路由层共享：
 * - Appender 收到 logback 事件 → 调用 [push]
 * - WebSocket 路由 → 订阅 [stream]，并可读取 [recent] 历史
 *
 * 历史缓冲固定 [bufferCapacity] 条；超过后丢弃最旧。
 */
public class LogStreamService(
    public val bufferCapacity: Int = 200,
) : AutoCloseable {

    private val buffer = ConcurrentLinkedDeque<LogEvent>()

    private val _stream = MutableSharedFlow<LogEvent>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )

    /** 实时日志流；订阅后只能收到订阅之后的事件，断线重连用 [recent] 拉历史。 */
    public val stream: SharedFlow<LogEvent> = _stream.asSharedFlow()

    /** 推送一条日志事件。线程安全。 */
    public fun push(event: LogEvent) {
        buffer.addLast(event)
        while (buffer.size > bufferCapacity) buffer.pollFirst()
        _stream.tryEmit(event)
    }

    /** 获取最近 [limit] 条日志的快照。 */
    public fun recent(limit: Int = bufferCapacity): List<LogEvent> {
        val snapshot = buffer.toList()
        return if (snapshot.size <= limit) snapshot else snapshot.subList(snapshot.size - limit, snapshot.size)
    }

    public override fun close() {
        buffer.clear()
    }

    public companion object {
        /**
         * 全局单例。LogStreamService 作为 logback Appender 与 WebConsoleServer 之间的桥梁，
         * Appender 在 logback.xml 加载阶段实例化，比 WebConsoleServer 早；用 object 单例保证两者共享。
         */
        public val instance: LogStreamService = LogStreamService()
    }
}

/**
 * Logback 自定义 Appender，把日志事件转发到 [LogStreamService.instance]。
 *
 * 在 `logback.xml` 中通过完整类名引用：
 * ```xml
 * <appender name="MEMORY" class="top.zoyn.xkbot.web.service.MemoryLogAppender" />
 * ```
 */
public class MemoryLogAppender : AppenderBase<ILoggingEvent>() {

    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
        .withZone(ZoneId.systemDefault())

    override fun append(event: ILoggingEvent) {
        val log = LogEvent(
            time = timeFormatter.format(Instant.ofEpochMilli(event.timeStamp)),
            level = event.level.toString(),
            logger = shortenLoggerName(event.loggerName),
            message = event.formattedMessage ?: "",
            thread = event.threadName ?: "",
        )
        LogStreamService.instance.push(log)
    }

    /** 缩短 logger 名: `top.zoyn.xkbot.command.BrigadierCommandRegistry` → `BrigadierCommandRegistry`。 */
    private fun shortenLoggerName(full: String): String =
        full.substringAfterLast('.')
}
