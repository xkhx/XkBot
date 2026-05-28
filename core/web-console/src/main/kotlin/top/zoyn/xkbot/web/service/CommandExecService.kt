package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * 命令执行请求。
 *
 * @property payload 完整命令文本，前端直接传，例如 `"plugin list"` / `"perms list"`。
 *  框架不要求带前缀（`/`），与控制台 stdin 行为一致；带前缀时由内部 trim。
 */
@Serializable
public data class ExecCommandRequest(
    val payload: String,
)

/**
 * 命令执行结果。
 *
 * @property status `executed` / `not_matched` / `cooling` / `failed`，与
 *  [top.zoyn.xkbot.api.command.ExecuteResult] 的 sealed 子类对应
 * @property exitCode brigadier dispatcher.execute 的返回值，仅 `executed` 时有意义
 * @property remainMillis `cooling` 时剩余冷却毫秒数
 * @property errorMessage `failed` 时的人类可读错误（已脱敏 stack trace）
 * @property output 命令执行期间通过 `source.reply(...)` 收集到的输出行；空数组表示无输出
 * @property elapsedMs 整体耗时（含 parse + 冷却判定 + execute）
 */
@Serializable
public data class ExecCommandResult(
    val status: String,
    val exitCode: Int? = null,
    val remainMillis: Long? = null,
    val errorMessage: String? = null,
    val output: List<String> = emptyList(),
    val elapsedMs: Long,
)

/**
 * 命令执行服务。
 *
 * 由 [WebConsoleServer] 注入 lambda：内部用 [top.zoyn.xkbot.api.command.ConsoleCommandSource]
 * 收集 reply 输出，调 [top.zoyn.xkbot.api.command.CommandRegistry.execute]，把 sealed
 * 结果映射为 [ExecCommandResult]。
 *
 * 权限语义：与控制台 stdin 完全一致——`ConsoleCommandSource.hasPermission` 永真，
 * 等于 OP；前端持有 admin token 即可调用所有命令。
 */
public class CommandExecService(
    private val executor: (suspend (payload: String) -> ExecCommandResult)? = null,
) {
    public val enabled: Boolean
        get() = executor != null

    public suspend fun execute(payload: String): ExecCommandResult =
        executor?.invoke(payload)
            ?: ExecCommandResult(
                status = "failed",
                errorMessage = "Web 控制台未启用命令执行",
                elapsedMs = 0L,
            )
}
