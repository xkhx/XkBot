package top.zoyn.xkbot.permission.xkperm

/**
 * 节点与通配匹配（纯函数，无 IO）。
 *
 * 合法形式：
 * - `*`
 * - `seg(.seg)*`
 * - `seg(.seg)*.*`，其中 `seg = [a-z0-9_-]+`
 *
 * 匹配语义：`a.b.*` 匹配 `a.b` 本身以及 `a.b.x`、`a.b.x.y`，但不匹配 `a.bc`。
 */
internal object NodeMatcher {

    private val SEGMENT = Regex("[a-z0-9_-]+")

    /** 统一小写并去首尾空白。 */
    fun normalize(node: String): String = node.trim().lowercase()

    /**
     * 校验节点格式。空串、`a..b`、`a.*.b`、`*.a`、中文等一律非法。
     */
    fun isValid(node: String): Boolean {
        val n = normalize(node)
        if (n.isEmpty()) return false
        if (n == "*") return true
        val parts = n.split(".")
        if (parts.any { it.isEmpty() }) return false
        val wildcard = parts.last() == "*"
        if (wildcard && parts.size == 1) return true
        val segments = if (wildcard) parts.dropLast(1) else parts
        if (segments.isEmpty()) return false
        return segments.all { SEGMENT.matches(it) }
    }

    /**
     * 具体度：精确匹配 = [Int.MAX_VALUE]；`a.b.*` = 前缀段数（2）；`*` = 0。
     *
     * 调用方应传合法节点；非法节点按 0 处理（不影响判定，只是排最后）。
     */
    fun specificity(pattern: String): Int {
        val p = normalize(pattern)
        if (p == "*") return 0
        if (!p.endsWith(".*")) return Int.MAX_VALUE
        return p.removeSuffix(".*").count { it == '.' } + 1
    }

    /** 通配模式是否匹配目标节点。 */
    fun matches(pattern: String, node: String): Boolean {
        val p = normalize(pattern)
        val n = normalize(node)
        if (p == "*") return true
        if (!p.endsWith(".*")) return p == n
        val prefix = p.removeSuffix(".*")
        // a.b.* 要匹配 a.b 本身，也要匹配 a.b.x；但不能匹配 a.bc
        return n == prefix || n.startsWith("$prefix.")
    }
}
