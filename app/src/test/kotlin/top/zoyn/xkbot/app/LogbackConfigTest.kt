package top.zoyn.xkbot.app

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.encoder.PatternLayoutEncoder
import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.AppenderBase
import ch.qos.logback.core.rolling.RollingFileAppender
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
    fun `STDOUT pattern 包含 highlight 与 cyan converter`() {
        val root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
        val stdout = root.getAppender("STDOUT")
        assertNotNull(stdout, "未找到 STDOUT appender")
        val pattern = (stdout.let {
            it.javaClass.getMethod("getEncoder").invoke(it) as PatternLayoutEncoder
        }).pattern
        assertTrue(pattern.contains("%highlight"), "STDOUT 应使用 %highlight 给级别上色: $pattern")
        assertTrue(pattern.contains("%cyan"), "STDOUT 应使用 %cyan 给 logger 上色: $pattern")
    }

    @Test
    fun `FILE pattern 不含 ANSI 着色 converter`() {
        val root = context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME)
        val file = root.getAppender("FILE") as RollingFileAppender<ILoggingEvent>
        val pattern = (file.encoder as PatternLayoutEncoder).pattern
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

    /** 简单 in-memory appender，用于断言事件分发到了 root。 */
    private class CaptureAppender : AppenderBase<ILoggingEvent>() {
        val events = mutableListOf<ILoggingEvent>()
        override fun append(eventObject: ILoggingEvent) {
            // 仅记 INFO 以上避免被 WARN/ERROR 噪声干扰；测试只 push INFO
            if (eventObject.level.isGreaterOrEqual(Level.INFO)) events += eventObject
        }
    }
}
