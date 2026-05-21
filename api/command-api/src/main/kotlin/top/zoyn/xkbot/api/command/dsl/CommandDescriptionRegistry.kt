package top.zoyn.xkbot.api.command.dsl

import java.util.concurrent.ConcurrentHashMap

/**
 * 命令描述注册表。存储顶层命令名 → 描述文本的映射。
 *
 * 由 [LiteralBuilder.description] 设置，[commands] 构建完后自动注册。
 * [top.zoyn.xkbot.command.HelpFormatter] 读取用于 `/help` 展示。
 */
public object CommandDescriptionRegistry {
    private val descriptions: ConcurrentHashMap<String, String> = ConcurrentHashMap()

    public fun register(name: String, description: String) {
        descriptions[name] = description
    }

    public fun get(name: String): String? = descriptions[name]

    public fun all(): Map<String, String> = descriptions.toMap()

    public fun unregister(name: String) {
        descriptions.remove(name)
    }
}
