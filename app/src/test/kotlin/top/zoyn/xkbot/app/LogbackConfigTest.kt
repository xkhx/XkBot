package top.zoyn.xkbot.app

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.encoder.PatternLayoutEncoder
import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import ch.qos.logback.core.rolling.RollingFileAppender
import ch.qos.logback.core.status.Status
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

/**
 * 验证 `app/src/main/resources/logback.xml` 的关键约束：
 *
 * - STDOUT pattern 含 `%highlight` / `%cyan` 颜色 converter
 * - FILE pattern 不包含 ANSI 着色 converter（保持纯文本）
 * - 普通运行日志写入 `logs/xkbot.log`，按日期滚动
 * - 聊天日志写入独立 `logs/chat.log`，按日期滚动
 * - `Chat` logger 走独立 appender 且 `additivity=false`，不会污染 `xkbot.log`
 */
class LogbackConfigTest {

    private val context = LoggerFactory.getILoggerFactory() as LoggerContext

    @BeforeEach
    fun loadProductionConfig() {
        // 用真实的 logback.xml 重新初始化，避免被测试 classpath 上其它 logback 配置干扰
        context.reset()
        val configurator = JoranConfigurator()
        configurator.context = context
        val resource = javaClass.classLoader.getResource("logback.xml")
            ?: error("logback.xml 不在测试 classpath 上；检查 app/src/main/resources")
        configurator.doConfigure(resource)
    }

    @AfterEach
    fun resetContext() {
        context.reset()
    }

    @Test
    fun `STDOUT pattern 包含 levelcolor 与 cyan converter 但方括号在外`() {
        val root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
        val stdout = root.getAppender("STDOUT")
        assertNotNull(stdout, "未找到 STDOUT appender")
        val pattern = (stdout.let {
            it.javaClass.getMethod("getEncoder").invoke(it) as PatternLayoutEncoder
        }).pattern
        assertTrue(pattern.contains("%levelcolor"), "STDOUT 应使用自定义 %levelcolor 给级别上色: $pattern")
        assertTrue(pattern.contains("%cyan"), "STDOUT 应使用 %cyan 给 logger 上色: $pattern")
        // 颜色 converter 必须仅包裹 level / logger 字段本身，方括号在外（保持原色）
        assertTrue(
            pattern.contains("[%levelcolor(%-5level)]"),
            "level 应是 [%levelcolor(...)] 形态，方括号在外: $pattern",
        )
        assertTrue(
            pattern.contains("[%cyan(%logger{0})]"),
            "logger 应是 [%cyan(...)] 形态，方括号在外: $pattern",
        )
    }

    @Test
    fun `FILE pattern 不含 ANSI 着色 converter`() {
        val root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
        val file = root.getAppender("FILE") as RollingFileAppender<ILoggingEvent>
        val pattern = (file.encoder as PatternLayoutEncoder).pattern
        assertFalse(pattern.contains("%levelcolor"), "FILE pattern 不应包含 %levelcolor: $pattern")
        assertFalse(pattern.contains("%highlight"), "FILE pattern 不应包含 %highlight: $pattern")
        assertFalse(pattern.contains("%cyan"), "FILE pattern 不应包含 %cyan: $pattern")
        assertFalse(pattern.contains("%boldRed"), "FILE pattern 不应包含 %boldRed: $pattern")
    }

    @Test
    fun `普通运行日志走 logs xkbot log`() {
        val root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
        val file = root.getAppender("FILE") as RollingFileAppender<ILoggingEvent>
        assertEquals("logs/xkbot.log", file.file.replace('\\', '/'))
    }

    @Test
    fun `Chat logger 配置 additivity 为 false`() {
        val chat = context.getLogger("Chat")
        assertFalse(chat.isAdditive, "Chat logger 必须 additivity=false，避免污染 xkbot.log")
    }

    @Test
    fun `Chat logger 挂 STDOUT 与 CHAT_FILE`() {
        val chat = context.getLogger("Chat")
        val appenders = chat.iteratorForAppenders().asSequence().map { it.name }.toList()
        assertTrue("STDOUT" in appenders, "Chat 应挂 STDOUT，appenders=$appenders")
        assertTrue("CHAT_FILE" in appenders, "Chat 应挂 CHAT_FILE，appenders=$appenders")
    }

    @Test
    fun `CHAT_FILE 写入 logs chat log`() {
        val chat = context.getLogger("Chat")
        @Suppress("UNCHECKED_CAST")
        val chatFile = chat.getAppender("CHAT_FILE") as RollingFileAppender<ILoggingEvent>
        assertEquals("logs/chat.log", chatFile.file.replace('\\', '/'))
        // 同样确认 chat 文件 pattern 无 ANSI
        val pattern = (chatFile.encoder as PatternLayoutEncoder).pattern
        assertFalse(pattern.contains("%highlight"))
        assertFalse(pattern.contains("%cyan"))
    }

    @Test
    fun `Chat 事件不会下沉到 xkbot log appender`() {
        // 在 root 上挂一个内存 appender，模拟 xkbot.log
        val root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
        val capture = CaptureAppender().also {
            it.context = context
            it.start()
        }
        root.addAppender(capture)

        try {
            LoggerFactory.getLogger("Chat").info("hello chat log")
            LoggerFactory.getLogger("top.zoyn.xkbot.app").info("hello main log")

            val captured = capture.events.map { it.formattedMessage }
            assertTrue("hello main log" in captured, "main 日志应能进入 root：$captured")
            assertFalse("hello chat log" in captured, "Chat 日志不应下沉到 root：$captured")
        } finally {
            root.detachAppender(capture)
        }
    }

    @Test
    fun `INFO WARN ERROR 渲染出对应 ANSI 颜色 方括号在颜色区间外`() {
        val root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
        val stdout = root.getAppender("STDOUT")!!
        @Suppress("UNCHECKED_CAST")
        val encoder = stdout.javaClass.getMethod("getEncoder").invoke(stdout) as PatternLayoutEncoder
        val layout = encoder.layout

        val infoLine = layout.doLayout(makeEvent(Level.INFO, "Chat", "hi"))
        val warnLine = layout.doLayout(makeEvent(Level.WARN, "Chat", "hi"))
        val errorLine = layout.doLayout(makeEvent(Level.ERROR, "Chat", "hi"))
        val debugLine = layout.doLayout(makeEvent(Level.DEBUG, "Chat", "hi"))

        // 颜色码：32=GREEN, 33=YELLOW, 31=RED, 39=DEFAULT_FG, 36=CYAN
        // 内容形如：`...时间 [\u001b[32mINFO \u001b[0;39m] [\u001b[36mChat\u001b[0;39m] hi\n`
        assertTrue(infoLine.contains("\u001b[32m"), "INFO 应含 GREEN(32) 转义：$infoLine")
        assertTrue(warnLine.contains("\u001b[33m"), "WARN 应含 YELLOW(33) 转义：$warnLine")
        assertTrue(errorLine.contains("\u001b[31m"), "ERROR 应含 RED(31) 转义：$errorLine")
        assertTrue(debugLine.contains("\u001b[39m"), "DEBUG 应含 DEFAULT_FG(39) 转义：$debugLine")

        // logger 永远 cyan
        assertTrue(infoLine.contains("\u001b[36m"), "logger 应含 CYAN(36) 转义：$infoLine")

        // 方括号在颜色区间外：渲染后 `[` 紧跟在「非 ANSI 字符 / 空格」后，颜色 ANSI 在 `[` 之后
        assertTrue(
            Regex("""\[\u001b\[\d+(;\d+)*m""").containsMatchIn(infoLine),
            "应能看到 `[` 紧接 ANSI 起始序列，证明方括号在外：$infoLine",
        )
    }

    @Test
    fun `logback 加载过程不应产生 WARN 或 ERROR status`() {
        // logback 1.5+ 行为：StatusManager 里只要有 WARN/ERROR 级别状态，就会把整段
        // status 历史 dump 到 stderr，造成"22:17:26,881 |-INFO in ..."这样的噪音。
        // 本测试断言生产 logback.xml 加载完后状态干净。
        val statuses = context.statusManager.copyOfStatusList
        val problematic = statuses.filter { it.level == Status.WARN || it.level == Status.ERROR }
        if (problematic.isNotEmpty()) {
            val dump = problematic.joinToString("\n") { s ->
                val cause = s.throwable?.let { " caused by ${it.javaClass.name}: ${it.message}" } ?: ""
                "[${levelName(s.level)}] ${s.origin?.javaClass?.simpleName}: ${s.message}$cause"
            }
            error("logback 加载产生了 ${problematic.size} 条 WARN/ERROR status，启动会刷屏：\n$dump")
        }
    }

    private fun levelName(level: Int): String = when (level) {
        Status.INFO -> "INFO"
        Status.WARN -> "WARN"
        Status.ERROR -> "ERROR"
        else -> level.toString()
    }

    private fun makeEvent(level: Level, loggerName: String, message: String): ILoggingEvent {
        val event = ch.qos.logback.classic.spi.LoggingEvent(
            /* fqcn = */ "test",
            /* logger = */ context.getLogger(loggerName),
            /* level = */ level,
            /* message = */ message,
            /* throwable = */ null,
            /* argArray = */ emptyArray(),
        )
        // PatternLayout 的 %d 会读 timeStamp；这里固定到一个时间避免测试断言带时间
        event.timeStamp = 0L
        return event
    }

    /** 简单 in-memory appender，用于断言事件分发到了 root。 */
    private class CaptureAppender : AppenderBase<ILoggingEvent>() {
        val events = mutableListOf<ILoggingEvent>()
        override fun append(eventObject: ILoggingEvent) {
            // 仅记 INFO 以上避免被 WARN/ERROR 噪声干扰；测试只 push INFO
            if (eventObject.level.isGreaterOrEqual(Level.INFO)) events += eventObject
        }
    }

    // ---- LuckPerms 日志分流 ----

    @Test
    fun `LuckPerms logger 配置 additivity 为 false`() {
        val lp = context.getLogger("LuckPerms")
        assertFalse(lp.isAdditive, "LuckPerms logger 必须 additivity=false，避免污染 xkbot.log")
    }

    @Test
    fun `LuckPerms logger 挂 STDOUT 与 LUCKPERMS_FILE`() {
        val lp = context.getLogger("LuckPerms")
        val appenders = lp.iteratorForAppenders().asSequence().map { it.name }.toList()
        assertTrue("STDOUT" in appenders, "LuckPerms 应挂 STDOUT，appenders=$appenders")
        assertTrue("LUCKPERMS_FILE" in appenders, "LuckPerms 应挂 LUCKPERMS_FILE，appenders=$appenders")
    }

    @Test
    fun `LUCKPERMS_FILE 写入 logs luckperms log`() {
        val lp = context.getLogger("LuckPerms")
        @Suppress("UNCHECKED_CAST")
        val lpFile = lp.getAppender("LUCKPERMS_FILE") as RollingFileAppender<ILoggingEvent>
        assertEquals("logs/luckperms.log", lpFile.file.replace('\\', '/'))
        val pattern = (lpFile.encoder as PatternLayoutEncoder).pattern
        assertFalse(pattern.contains("%highlight"), "LP 文件日志不应含 %highlight")
        assertFalse(pattern.contains("%cyan"), "LP 文件日志不应含 %cyan")
    }

    @Test
    fun `LuckPerms 子 logger 继承 LuckPerms 配置不进 root`() {
        val root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
        val capture = CaptureAppender().also {
            it.context = context
            it.start()
        }
        root.addAppender(capture)

        try {
            LoggerFactory.getLogger("LuckPerms.Dependency").info("dep progress")
            LoggerFactory.getLogger("LuckPerms.Runtime").info("runtime attach")
            LoggerFactory.getLogger("LuckPerms.Plugin").info("plugin enable")
            val captured = capture.events.map { it.formattedMessage }
            assertFalse("dep progress" in captured, "LuckPerms.Dependency 不应下沉到 root")
            assertFalse("runtime attach" in captured, "LuckPerms.Runtime 不应下沉到 root")
            assertFalse("plugin enable" in captured, "LuckPerms.Plugin 不应下沉到 root")
        } finally {
            root.detachAppender(capture)
        }
    }
}
