package top.zoyn.xkbot.web.service

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * [CommandExecService] 是个薄壳，把 lambda 输出原样转交。本测试只覆盖：
 * - lambda 缺失时返回兜底"未启用"
 * - 注入了 lambda 时透传结果
 *
 * 真实命令执行链路（含 prefix 剥离 / ConsoleCommandSource / ExecuteResult 映射）
 * 在 BootstrapMain.executeWebCommand 内部，由集成场景验证。
 */
class CommandExecServiceTest {

    @Test
    fun `lambda 未注入时返回失败兜底`() = runBlocking {
        val service = CommandExecService(executor = null)
        val r = service.execute("plugin list")
        assertEquals("failed", r.status)
        assertEquals("Web 控制台未启用命令执行", r.errorMessage)
        assertEquals(0L, r.elapsedMs)
        assertNull(r.exitCode)
        assertEquals(emptyList<String>(), r.output)
    }

    @Test
    fun `lambda 注入后透传结果`() = runBlocking {
        val expected = ExecCommandResult(
            status = "executed",
            exitCode = 1,
            output = listOf("hello", "world"),
            elapsedMs = 12,
        )
        var capturedPayload: String? = null
        val service = CommandExecService { payload ->
            capturedPayload = payload
            expected
        }
        val r = service.execute("status")
        assertEquals("status", capturedPayload)
        assertEquals(expected, r)
    }
}
