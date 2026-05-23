package top.zoyn.xkbot.api.command.dsl

import java.util.concurrent.ConcurrentHashMap

/**
 * 命令描述注册表。存储命令路径 → 描述文本的映射，以及别名关系。
 *
 * 路径格式: 
 * - 顶层命令: `"ping"`
 * - 子命令: `"plugin/list"`、`"plugin/load"`
 *
 * 由 [LiteralBuilder.description] 设置，[commands] 构建完后自动注册。
 * [top.zoyn.xkbot.command.HelpFormatter] 读取用于 `/help` 展示。
 */
public object CommandDescriptionRegistry {
    private val descriptions: ConcurrentHashMap<String, String> = ConcurrentHashMap()
    /** alias → primary name */
    private val aliases: ConcurrentHashMap<String, String> = ConcurrentHashMap()

    public fun register(name: String, description: String) {
        descriptions[name] = description
    }

    /** 注册别名关系: [alias] 是 [primaryName] 的别名。 */
    public fun registerAlias(alias: String, primaryName: String) {
        aliases[alias] = primaryName
    }

    public fun get(name: String): String? = descriptions[name]

    /** 获取指定前缀下的所有子路径描述。例如 prefix="plugin" 返回 {"plugin/list" → "...", ...}。 */
    public fun childrenOf(prefix: String): Map<String, String> {
        val p = "$prefix/"
        return descriptions.filterKeys { it.startsWith(p) }
    }

    public fun all(): Map<String, String> = descriptions.toMap()

    /** 获取某个主命令的所有别名。 */
    public fun aliasesOf(primaryName: String): List<String> =
        aliases.entries.filter { it.value == primaryName }.map { it.key }.sorted()

    /** 判断某个名字是否是别名（不是主命令）。 */
    public fun isAlias(name: String): Boolean = aliases.containsKey(name)

    /** 把别名解析为主命令名；若 [name] 不是别名则返回 null。 */
    public fun resolveAlias(name: String): String? = aliases[name]

    public fun unregister(name: String) {
        descriptions.remove(name)
        // 同时移除该命令下的所有子路径描述
        val prefix = "$name/"
        descriptions.keys.removeIf { it.startsWith(prefix) }
        aliases.entries.removeIf { it.value == name || it.key == name }
    }
}
