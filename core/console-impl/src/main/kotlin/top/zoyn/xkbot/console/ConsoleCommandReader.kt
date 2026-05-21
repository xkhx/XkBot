package top.zoyn.xkbot.console

import com.mojang.brigadier.exceptions.CommandSyntaxException
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.command.ConsoleCommandSource
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 从 [input]（默认 [System.in]）读行并喂给 [registry] 的 dispatcher。
 *
 * - 单独后台线程，不占协程
 * - 每行 trim 后非空才尝试 parse + execute
 * - EOF / [stop] 后线程退出，但不主动 `System.exit`
 * - dispatcher 抛 [CommandSyntaxException] 时把 message 输出到 [output]；其它异常打 stack 到 logger
 *
 * 通过把 [input] / [output] 注入，方便单元测试；生产用法见 [start]。
 */
public class ConsoleCommandReader(
    private val registry: CommandRegistry,
    private val input: InputStream = System.`in`,
    private val output: (String) -> Unit = ::println,
    private val onExitRequested: (() -> Unit)? = null,
) {

    private val logger = LoggerFactory.getLogger(ConsoleCommandReader::class.java)
    private val running = AtomicBoolean(false)
    private var thread: Thread? = null
    private val source = ConsoleCommandSource(output)

    /** 标记当前 reader 是否还在跑。 */
    public val isRunning: Boolean get() = running.get()

    /**
     * 启动后台读线程。重复调用安全: 第一次返回后再调直接忽略。
     */
    public fun start() {
        if (!running.compareAndSet(false, true)) return
        val t = Thread({ runLoop() }, "xkbot-console")
        t.isDaemon = true
        t.start()
        thread = t
        logger.info("控制台命令已启用，输入 `help` 查看可用命令。")
    }

    /**
     * 通知后台线程退出。线程会在下一次 readLine 解除阻塞后退出（关闭 [input] 或 EOF）。
     */
    public fun stop() {
        if (!running.compareAndSet(true, false)) return
        // BufferedReader 没法从外部强制中断；这里只设标志位，后台线程在读到 EOF 或 IOException 时退出。
        thread?.interrupt()
    }

    private fun runLoop() {
        BufferedReader(InputStreamReader(input, StandardCharsets.UTF_8)).use { reader ->
            while (running.get()) {
                val line = try {
                    reader.readLine() ?: break // EOF
                } catch (ie: InterruptedException) {
                    break
                } catch (t: Throwable) {
                    if (running.get()) {
                        logger.warn("控制台读取异常", t)
                    }
                    break
                }
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed == "stop" || trimmed == "exit" || trimmed == "quit") {
                    output("正在关停 XkBot...")
                    onExitRequested?.invoke()
                    break
                }
                handleLine(trimmed)
            }
        }
        running.set(false)
    }

    private fun handleLine(line: String) {
        try {
            // runBlocking 是必要的: dispatcher.execute 内部 runBlocking 包裹的 suspend executes
            // 必须在阻塞上下文里跑；这里反正在独立线程，不会卡 main loop
            runBlocking {
                when (val result = registry.execute(line, source)) {
                    is top.zoyn.xkbot.api.command.ExecuteResult.Executed -> Unit
                    top.zoyn.xkbot.api.command.ExecuteResult.NotMatched ->
                        output("命令解析失败: Unknown command \"$line\"")
                    is top.zoyn.xkbot.api.command.ExecuteResult.Cooling -> Unit
                    is top.zoyn.xkbot.api.command.ExecuteResult.Failed -> {
                        val cause = result.cause
                        if (cause is CommandSyntaxException) {
                            output("命令解析失败: ${cause.message}")
                        } else {
                            logger.error("控制台命令执行异常: line={}", line, cause)
                            output("命令执行出错: ${cause.message ?: cause.javaClass.simpleName}")
                        }
                    }
                }
            }
        } catch (ex: Throwable) {
            logger.error("控制台命令派发异常: line={}", line, ex)
            output("命令执行出错: ${ex.message ?: ex.javaClass.simpleName}")
        }
    }
}
