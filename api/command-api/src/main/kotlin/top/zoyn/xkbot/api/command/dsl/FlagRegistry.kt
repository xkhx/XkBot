package top.zoyn.xkbot.api.command.dsl

import com.mojang.brigadier.tree.CommandNode
import java.util.concurrent.ConcurrentHashMap

/**
 * Flag 参数定义。
 *
 * @param name flag 名（不含 `-` 前缀），如 `"g"`
 * @param description 描述文本，用于 help/菜单展示
 * @param hasValue true 表示 `-g 123`（带值），false 表示 `-f`（boolean 开关）
 */
public data class FlagDef(
    val name: String,
    val description: String = "",
    val hasValue: Boolean = true,
)

/**
 * 全局 Flag 注册表。
 *
 * 命令节点通过 DSL 的 `flag()` / `booleanFlag()` 声明 flag 后，
 * 框架在 build 阶段将 [FlagDef] 注册到对应节点上。
 *
 * 执行阶段通过 [collectAll] 递归收集整棵命令子树上声明的所有 flag，
 * 用于从 payload 中预提取 flag token。
 */
public object FlagRegistry {

    private val registry = ConcurrentHashMap<CommandNode<*>, List<FlagDef>>()

    /** 为指定节点注册 flag 声明列表。 */
    public fun register(node: CommandNode<*>, flags: List<FlagDef>) {
        if (flags.isEmpty()) return
        registry[node] = flags
    }

    /** 获取指定节点上直接声明的 flags。 */
    public fun flagsOf(node: CommandNode<*>): List<FlagDef> =
        registry[node] ?: emptyList()

    /** 清除指定节点的 flag 注册（卸载命令时调用）。 */
    public fun clear(node: CommandNode<*>) {
        registry.remove(node)
    }

    /**
     * 递归收集 [node] 及其所有后代节点上声明的 flags，按 name 去重。
     *
     * 返回 `Map<flag name, FlagDef>`；若父子节点声明了同名 flag，子节点（更深处）的
     * 定义会覆盖父节点的定义。
     */
    public fun collectAll(node: CommandNode<*>): Map<String, FlagDef> {
        val result = LinkedHashMap<String, FlagDef>()
        collectRecursive(node, result)
        return result
    }

    private fun collectRecursive(node: CommandNode<*>, acc: MutableMap<String, FlagDef>) {
        val flags = registry[node]
        if (flags != null) {
            for (def in flags) acc[def.name] = def
        }
        for (child in node.children) {
            collectRecursive(child, acc)
        }
    }
}
