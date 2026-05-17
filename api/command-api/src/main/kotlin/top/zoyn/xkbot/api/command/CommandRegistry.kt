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
}
