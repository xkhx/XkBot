package top.zoyn.xkbot.permission.xkperm

import top.zoyn.xkbot.api.permission.PermissionGroup

/**
 * 判定用的**只读内存快照**（纯数据，判定过程不做任何 IO）。
 *
 * 由 Provider 从存储加载后交给 [Resolver]；作用域一律用 `Long` 表示（`0` = 全局）。
 */
internal data class NodeRow(
    val node: String,
    val value: Boolean,
    val scope: Long,
    val expiresAt: Long? = null,
)

internal data class ParentRow(
    val group: String,
    val scope: Long,
    val expiresAt: Long? = null,
)

internal class Snapshot(
    /** 组名 → 组定义（含权重与 builtin）。 */
    val groups: Map<String, PermissionGroup> = emptyMap(),
    /** QQ 号 → 该用户自身的节点。 */
    val userNodes: Map<Long, List<NodeRow>> = emptyMap(),
    /** 组名 → 该组的节点。 */
    val groupNodes: Map<String, List<NodeRow>> = emptyMap(),
    /** QQ 号 → 用户加入的组（可带作用域与过期）。 */
    val userParents: Map<Long, List<ParentRow>> = emptyMap(),
    /** 组名 → 父组（只允许全局作用域）。 */
    val groupParents: Map<String, List<ParentRow>> = emptyMap(),
    /** 所有行里最小的过期时刻；null 表示没有临时授权。用于「是否需要重建快照」的快速判断。 */
    val nextExpiryAt: Long? = null,
) {

    fun weightOf(group: String): Int = groups[group]?.weight ?: 0

    val nodeCount: Int get() = userNodes.values.sumOf { it.size } + groupNodes.values.sumOf { it.size }
    val parentCount: Int get() = userParents.values.sumOf { it.size } + groupParents.values.sumOf { it.size }
}
