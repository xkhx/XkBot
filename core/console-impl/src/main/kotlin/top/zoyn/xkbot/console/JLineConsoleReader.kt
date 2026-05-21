package top.zoyn.xkbot.console

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.exceptions.CommandSyntaxException
import kotlinx.coroutines.runBlocking
import org.jline.reader.Candidate
import org.jline.reader.Completer
import org.jline.reader.EndOfFileException
import org.jline.reader.LineReader
import org.jline.reader.LineReaderBuilder
import org.jline.reader.ParsedLine
import org.jline.reader.UserInterruptException
import org.jline.terminal.Terminal
import org.jline.terminal.TerminalBuilder
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.CommandSource
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 基于 JLine3 的控制台命令读取器。
 *
 * 相比 [ConsoleCommandReader] 的优势: 
 * - Tab 补全: 利用 Brigadier 的 `getCompletionSuggestions` 提供命令/参数建议
 * - 历史记录: 上下箭头翻阅历史命令
 * - 行编辑: 左右移动光标、Home/End、删除等
 *
 * 日志输出兼容: 启动时把 System.out/err 重定向到 JLine 的 Terminal writer，
 * 后台线程的 logback 输出会自动显示在编辑行上方，不会打断正在输入的命令。
 *
 * 如果 JLine 不在 classpath 上，框架会 fallback 到 [ConsoleCommandReader]。
 */
public class JLineConsoleReader(
    private val registry: CommandRegistry,
    private val onExitRequested: (() -> Unit)? = null,
) {

    private val logger = LoggerFactory.getLogger(JLineConsoleReader::class.java)
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null
    private var terminal: Terminal? = null
    private var lineReader: LineReader? = null
    private var originalOut: PrintStream? = null
    private var originalErr: PrintStream? = null

    public val isRunning: Boolean get() = running.get()

    public fun start() {
        if (!running.compareAndSet(false, true)) return
        // 禁用 JLine jansi provider deprecated 警告（JDK 21 上 FFM 不完全可用，仍需 jansi）
        System.setProperty("org.jline.terminal.disableDeprecatedProviderWarning", "true")
        val term = TerminalBuilder.builder()
            .system(true)
            .jansi(true)
            .build()
        // 如果创建的是 dumb terminal（无法支持补全/行编辑），主动放弃让外层 fallback
        if (term.type == "dumb" || term.type == "dumb-color") {
            term.close()
            running.set(false)
            throw IllegalStateException("JLine 创建了 dumb terminal，不支持交互功能")
        }
        terminal = term

        val source = ConsoleCommandSource(::printOutput)
        val completer = BrigadierCompleter(registry.dispatcher(), source)

        val reader = LineReaderBuilder.builder()
            .terminal(term)
            .completer(completer)
            .option(LineReader.Option.DISABLE_EVENT_EXPANSION, true)
            .build()
        lineReader = reader

        // 重定向 System.out/err 到 JLine terminal writer，
        // 让 logback ConsoleAppender 的输出不打断正在编辑的行
        redirectSystemStreams(reader)

        val t = Thread({ runLoop(reader, source) }, "xkbot-console-jline")
        t.isDaemon = true
        t.start()
        thread = t
        logger.info("控制台命令已启用（JLine），输入 `help` 查看可用命令，Tab 补全可用。")
    }

    public fun stop() {
        if (!running.compareAndSet(true, false)) return
        restoreSystemStreams()
        thread?.interrupt()
        runCatching { terminal?.close() }
    }

    private fun printOutput(text: String) {
        val reader = lineReader
        if (reader != null) {
            reader.printAbove(text)
        } else {
            println(text)
        }
    }

    /**
     * 把 System.out/err 替换为写入 JLine [LineReader.printAbove] 的 PrintStream。
     * 这样 logback 的 ConsoleAppender 写 System.out 时，输出会自动出现在编辑行上方。
     */
    private fun redirectSystemStreams(reader: LineReader) {
        originalOut = System.out
        originalErr = System.err
        System.setOut(PrintStream(JLineOutputStream(reader), true, Charsets.UTF_8))
        System.setErr(PrintStream(JLineOutputStream(reader), true, Charsets.UTF_8))
    }

    private fun restoreSystemStreams() {
        originalOut?.let { System.setOut(it) }
        originalErr?.let { System.setErr(it) }
        originalOut = null
        originalErr = null
    }

    private fun runLoop(reader: LineReader, source: ConsoleCommandSource) {
        while (running.get()) {
            val line = try {
                reader.readLine("> ")
            } catch (_: UserInterruptException) {
                // Ctrl+C
                continue
            } catch (_: EndOfFileException) {
                // Ctrl+D / EOF
                break
            } catch (t: Throwable) {
                if (running.get()) {
                    logger.warn("JLine 读取异常", t)
                }
                break
            }
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed == "stop" || trimmed == "exit" || trimmed == "quit") {
                printOutput("正在关停 XkBot...")
                onExitRequested?.invoke()
                break
            }
            handleLine(trimmed, source)
        }
        running.set(false)
    }

    private fun handleLine(line: String, source: ConsoleCommandSource) {
        try {
            runBlocking {
                when (val result = registry.execute(line, source)) {
                    is top.zoyn.xkbot.api.command.ExecuteResult.Executed -> Unit
                    top.zoyn.xkbot.api.command.ExecuteResult.NotMatched ->
                        printOutput("命令解析失败: Unknown command \"$line\"")
                    is top.zoyn.xkbot.api.command.ExecuteResult.Cooling -> Unit
                    is top.zoyn.xkbot.api.command.ExecuteResult.Failed -> {
                        val cause = result.cause
                        if (cause is CommandSyntaxException) {
                            printOutput("命令解析失败: ${cause.message}")
                        } else {
                            logger.error("控制台命令执行异常: line={}", line, cause)
                            printOutput("命令执行出错: ${cause.message ?: cause.javaClass.simpleName}")
                        }
                    }
                }
            }
        } catch (ex: Throwable) {
            logger.error("控制台命令派发异常: line={}", line, ex)
            printOutput("命令执行出错: ${ex.message ?: ex.javaClass.simpleName}")
        }
    }
}

/**
 * 把写入的字节按行拆分，每完整一行调用 [LineReader.printAbove]。
 * 这样 logback 输出的每行日志都会正确显示在 JLine 编辑行上方。
 */
private class JLineOutputStream(
    private val reader: LineReader,
) : OutputStream() {

    private val buffer = ByteArrayOutputStream()

    @Synchronized
    override fun write(b: Int) {
        if (b == '\n'.code) {
            flush()
        } else {
            buffer.write(b)
        }
    }

    @Synchronized
    override fun write(b: ByteArray, off: Int, len: Int) {
        var start = off
        for (i in off until off + len) {
            if (b[i] == '\n'.code.toByte()) {
                buffer.write(b, start, i - start)
                flush()
                start = i + 1
            }
        }
        if (start < off + len) {
            buffer.write(b, start, off + len - start)
        }
    }

    @Synchronized
    override fun flush() {
        if (buffer.size() > 0) {
            val line = buffer.toString(Charsets.UTF_8)
            buffer.reset()
            // 去掉尾部 \r（Windows CRLF）
            val cleaned = if (line.endsWith('\r')) line.dropLast(1) else line
            reader.printAbove(cleaned)
        }
    }
}

/**
 * Brigadier → JLine3 补全桥接。
 *
 * 把当前输入交给 Brigadier 的 `getCompletionSuggestions`，把结果转为 JLine [Candidate]。
 */
private class BrigadierCompleter(
    private val dispatcher: CommandDispatcher<CommandSource>,
    private val source: CommandSource,
) : Completer {

    override fun complete(reader: LineReader, line: ParsedLine, candidates: MutableList<Candidate>) {
        val buffer = line.line()
        val cursor = line.cursor()
        val parseResults = dispatcher.parse(buffer.substring(0, cursor), source)
        val suggestions = dispatcher.getCompletionSuggestions(parseResults).join()
        for (suggestion in suggestions.list) {
            candidates.add(Candidate(suggestion.text, suggestion.text, null, suggestion.tooltip?.string, null, null, true))
        }
    }
}
