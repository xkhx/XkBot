package top.zoyn.xkbot.api.command.cooldown

import com.mojang.brigadier.tree.CommandNode
import top.zoyn.xkbot.api.command.CommandSource
import java.util.Collections
import java.util.IdentityHashMap

/**
 * 命令节点 → 冷却规则（节点级内联） + 具名共享冷却 + 节点级 onCooling 回调 的全局索引。
 *
 * 这里使用 [IdentityHashMap]: 节点对象的 hashCode / equals 不可控（brigadier 内部），
 * 必须严格按引用比较。
 *
 * 由 [top.zoyn.xkbot.api.command.dsl.LiteralBuilder] / [top.zoyn.xkbot.api.command.dsl.ArgBuilder]
 * 在 DSL 解析时写入；由 dispatcher 在执行前读取；由 [CommandRegistry] 实现端在节点注销时清理。
 *
 * 不是公共 API（`internal` 给同模块用），但因为索引需要被 `command-brigadier` 模块跨 module 访问，
 * 这里暴露为 public。
 */
public object CooldownNodeRegistry {

    private val rules: MutableMap<CommandNode<CommandSource>, MutableList<CooldownRuleSpec>> =
        Collections.synchronizedMap(IdentityHashMap())

    private val sharedCooldowns: MutableMap<CommandNode<CommandSource>, MutableList<Cooldown>> =
        Collections.synchronizedMap(IdentityHashMap())

    private val coolingHandlers: MutableMap<CommandNode<CommandSource>, NodeCoolingHandler> =
        Collections.synchronizedMap(IdentityHashMap())

    /** 给节点追加一条内联冷却规则。 */
    public fun addRule(node: CommandNode<CommandSource>, rule: CooldownRuleSpec) {
        rules.computeIfAbsent(node) { mutableListOf() }.add(rule)
    }

    /** 给节点追加一个具名共享冷却（同一 [Cooldown] 对象可挂在多个节点上）。 */
    public fun addSharedCooldown(node: CommandNode<CommandSource>, cooldown: Cooldown) {
        sharedCooldowns.computeIfAbsent(node) { mutableListOf() }.add(cooldown)
    }

    /** 设置节点级的 onCooling 回调；同节点重复设置以最后一次为准。 */
    public fun setCoolingHandler(node: CommandNode<CommandSource>, handler: NodeCoolingHandler) {
        coolingHandlers[node] = handler
    }

    /** 读取节点的内联规则（未设置返回空列表）。 */
    public fun rulesOf(node: CommandNode<CommandSource>): List<CooldownRuleSpec> =
        rules[node]?.toList() ?: emptyList()

    /** 读取节点的具名共享冷却（未设置返回空列表）。 */
    public fun sharedCooldownsOf(node: CommandNode<CommandSource>): List<Cooldown> =
        sharedCooldowns[node]?.toList() ?: emptyList()

    /** 读取节点的 onCooling 回调（未设置返回 null）。 */
    public fun coolingHandlerOf(node: CommandNode<CommandSource>): NodeCoolingHandler? =
        coolingHandlers[node]

    /**
     * 移除节点上的所有冷却数据。命令节点注销时由 [top.zoyn.xkbot.api.command.CommandRegistry]
     * 实现端调用，避免长生存进程下的 memory leak。
     *
     * 该方法**只清当前节点**；如果是子树注销，调用方应递归地对每个 [CommandNode] 调用一次。
     */
    public fun clear(node: CommandNode<CommandSource>) {
        rules.remove(node)
        sharedCooldowns.remove(node)
        coolingHandlers.remove(node)
    }
}

/**
 * 节点级 onCooling 回调。dispatcher 在 predict 阶段命中时只调用一次（剩余时间最长的桶），
 * 命中桶的 [CooldownRuleSpec] 与 [remainMillis] 透传给回调。
 */
public fun interface NodeCoolingHandler {
    public suspend operator fun invoke(source: CommandSource, rule: CooldownRuleSpec, remainMillis: Long)
}
