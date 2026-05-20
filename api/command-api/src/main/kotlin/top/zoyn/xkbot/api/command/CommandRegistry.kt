package top.zoyn.xkbot.api.command

import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.tree.LiteralCommandNode

/**
 * 命令注册中心。
 *
 * 实现见 `command-brigadier` 模块。
 */
public interface CommandRegistry {

    /** 共享 dispatcher，DSL 与原生使用方都基于它。 */
    public fun dispatcher(): CommandDispatcher<CommandSource>

    /**
     * 注册一个已构建好的字面量命令节点；返回的句柄关闭时会从 dispatcher 摘除节点。
     */
    public fun register(node: LiteralCommandNode<CommandSource>): AutoCloseable

    /**
     * 解析并执行一条命令，过程中应用所有节点链上挂着的内联冷却规则与具名共享冷却
     * （predict-then-commit）。
     *
     * - 任一桶拒绝时，所有桶均不消费；调用方收到 [ExecuteResult.Cooling] 后应该结束本次处理，
     *   是否输出回执由实现层决定（默认会触发节点级 onCooling 回调，未设置时打印兜底文本）。
     * - 全部通过时统一 commit + 调底层 dispatcher.execute。
     *
     * 当 [payload] 解析不出任何命令节点时返回 [ExecuteResult.NotMatched]，调用方可视为"不是命令"。
     */
    public suspend fun execute(payload: String, source: CommandSource): ExecuteResult
}

/** [CommandRegistry.execute] 的结果。 */
public sealed interface ExecuteResult {
    /** 命令成功执行；[exitCode] 是 brigadier dispatcher.execute 的返回值。 */
    public data class Executed(public val exitCode: Int) : ExecuteResult

    /** payload 无法 parse 到已注册命令；调用方通常静默忽略。 */
    public data object NotMatched : ExecuteResult

    /** 命中冷却；实现层已触发回执。剩余时间最长的桶 [remainMillis]。 */
    public data class Cooling(public val remainMillis: Long) : ExecuteResult

    /** 命令本体执行抛异常或 brigadier syntax 异常。 */
    public data class Failed(public val cause: Throwable) : ExecuteResult
}
