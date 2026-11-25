package top.zoyn.xkbot.permission.xkperm

/**
 * 组继承图（纯函数）。
 *
 * 只做两件事：给判定算出「组 → (继承距离, 路径)」，给写入校验查环。
 */
internal object InheritanceGraph {

    /** 继承结果：组名 → (距离, 路径)。路径含自身（`vip` 的路径是 `["vip"]`）。 */
    data class Node(val distance: Int, val via: List<String>)

    /**
     * 从 [seeds]（组名 → 初始距离 / 初始路径）出发做 BFS，返回包含种子在内的全部可达组。
     *
     * 同一组有多条路径时取最短；距离相同取路径字典序最小的一条，保证结果可复现。
     */
    fun distances(
        seeds: Map<String, Node>,
        parentsOf: (String) -> List<String>,
    ): Map<String, Node> {
        val result = LinkedHashMap<String, Node>()
        val queue = ArrayDeque<String>()

        for ((group, node) in seeds.entries.sortedBy { it.key }) {
            val existing = result[group]
            if (existing == null || node.distance < existing.distance) {
                result[group] = node
                queue += group
            }
        }

        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            val currentDist = result[current]?.distance ?: continue
            val currentPath = result[current]?.via ?: listOf(current)
            for (parent in parentsOf(current).distinct().sorted()) {
                val candidate = Node(currentDist + 1, currentPath + parent)
                val existing = result[parent]
                val better = existing == null ||
                    candidate.distance < existing.distance ||
                    (candidate.distance == existing.distance && candidate.via.joinToString("\u0000") <
                        existing.via.joinToString("\u0000"))
                if (better) {
                    result[parent] = candidate
                    queue += parent
                }
            }
        }
        return result
    }

    /** 直接加入的组的距离为 0，路径为自身。 */
    fun seeds(groups: Collection<String>): Map<String, Node> =
        groups.distinct().associateWith { Node(0, listOf(it)) }

    /**
     * 从 [start] 出发是否能回到自己（自继承、两节点环、多节点环）。
     *
     * 写入校验用：`addParent` 前对「组 → 组」做一次检查。
     */
    fun hasCycle(start: String, parentsOf: (String) -> List<String>): Boolean {
        val visited = HashSet<String>()
        val stack = ArrayDeque<String>()
        parentsOf(start).forEach { stack += it }
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            if (current == start) return true
            if (!visited.add(current)) continue
            parentsOf(current).forEach { stack += it }
        }
        return false
    }

    /** 整图是否有环（供批量校验 / 测试）。 */
    fun hasAnyCycle(parents: Map<String, List<String>>): Boolean =
        parents.keys.any { hasCycle(it) { name -> parents[name].orEmpty() } }
}
