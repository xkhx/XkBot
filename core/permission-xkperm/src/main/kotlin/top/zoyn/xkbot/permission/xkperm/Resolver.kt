package top.zoyn.xkbot.permission.xkperm

import top.zoyn.xkbot.api.permission.CheckTrace
import top.zoyn.xkbot.api.permission.GroupRole
import top.zoyn.xkbot.api.permission.Holder
import top.zoyn.xkbot.api.permission.PermScope
import top.zoyn.xkbot.api.permission.ResolveLayer
import top.zoyn.xkbot.api.permission.TraceHit
import top.zoyn.xkbot.api.permission.Tristate

/**
 * 判定算法（纯函数，无 IO）。
 *
 * 层次（从上到下，某层得出结果立即返回）：
 * ```
 * 0  超级管理员                          → TRUE
 * L1 USER_LOCAL    用户自身节点 @ 本群
 * L2 USER_GLOBAL   用户自身节点 @ 全局
 * L3 GROUP_LOCAL   用户加入的组（含继承闭包）@ 本群
 * L4 GROUP_GLOBAL  同上 @ 全局
 * L5 ROLE_LOCAL    身份组（含继承闭包）@ 本群
 * L6 ROLE_GLOBAL   同上 @ 全局
 * L7 DEFAULT_LOCAL default（含继承闭包）@ 本群
 * L8 DEFAULT_GLOBAL 同上 @ 全局
 * 全未命中                              → UNDEFINED
 * ```
 * 层内比较：继承距离小 → 具体度大 → 组权重大；仍并列且值不一致时 **FALSE 胜**。
 */
internal object Resolver {

    const val BUILTIN_DEFAULT: String = "default"
    const val BUILTIN_MEMBER: String = "qq.member"
    const val BUILTIN_ADMIN: String = "qq.admin"
    const val BUILTIN_OWNER: String = "qq.owner"

    /** 身份展开：内置规则，不依赖继承数据。 */
    private fun identitySeeds(role: GroupRole): Map<String, InheritanceGraph.Node> = when (role) {
        GroupRole.OWNER -> mapOf(
            BUILTIN_OWNER to InheritanceGraph.Node(0, listOf(BUILTIN_OWNER)),
            BUILTIN_ADMIN to InheritanceGraph.Node(1, listOf(BUILTIN_OWNER, BUILTIN_ADMIN)),
            BUILTIN_MEMBER to InheritanceGraph.Node(2, listOf(BUILTIN_OWNER, BUILTIN_ADMIN, BUILTIN_MEMBER)),
        )
        GroupRole.ADMIN -> mapOf(
            BUILTIN_ADMIN to InheritanceGraph.Node(0, listOf(BUILTIN_ADMIN)),
            BUILTIN_MEMBER to InheritanceGraph.Node(1, listOf(BUILTIN_ADMIN, BUILTIN_MEMBER)),
        )
        GroupRole.MEMBER, GroupRole.UNKNOWN ->
            mapOf(BUILTIN_MEMBER to InheritanceGraph.Node(0, listOf(BUILTIN_MEMBER)))
    }

    /** 快速判定（不收集候选）。 */
    fun check(
        snapshot: Snapshot,
        superusers: Set<Long>,
        qq: Long,
        gid: Long?,
        role: GroupRole,
        node: String,
        now: Long,
    ): Tristate = resolve(snapshot, superusers, qq, gid, role, node, now, collectTrace = false).result

    /** 完整判定（带候选与继承路径），供 `/perm check` 与 Web 使用。 */
    fun explain(
        snapshot: Snapshot,
        superusers: Set<Long>,
        qq: Long,
        gid: Long?,
        role: GroupRole,
        node: String,
        now: Long,
    ): CheckTrace = resolve(snapshot, superusers, qq, gid, role, node, now, collectTrace = true)

    fun resolve(
        snapshot: Snapshot,
        superusers: Set<Long>,
        qq: Long,
        gid: Long?,
        role: GroupRole,
        node: String,
        now: Long,
        collectTrace: Boolean,
    ): CheckTrace {
        val normalized = NodeMatcher.normalize(node)

        if (qq in superusers) {
            return CheckTrace(normalized, Tristate.TRUE, superuser = true, decidedBy = null, candidates = emptyList())
        }

        val active = { row: ParentRow -> row.expiresAt == null || row.expiresAt > now }

        // 组 → 组继承闭包（全局作用域）
        val parentsOf = { name: String ->
            snapshot.groupParents[name].orEmpty().filter(active).map { it.group }
        }

        // 用户加入的组：作用域为全局或本群，未过期
        val joinedGroups = snapshot.userParents[qq].orEmpty()
            .filter(active)
            .filter { gid == null || it.scope == 0L || it.scope == gid }
            .map { it.group }

        val groupClosure = InheritanceGraph.distances(InheritanceGraph.seeds(joinedGroups), parentsOf)
        val roleClosure = if (gid == null) {
            emptyMap()
        } else {
            InheritanceGraph.distances(identitySeeds(role), parentsOf)
        }
        val defaultClosure = InheritanceGraph.distances(
            InheritanceGraph.seeds(listOf(BUILTIN_DEFAULT)),
            parentsOf,
        )

        val layers = buildList {
            if (gid != null) add(ResolveLayer.USER_LOCAL to gid)
            add(ResolveLayer.USER_GLOBAL to 0L)
            if (gid != null) add(ResolveLayer.GROUP_LOCAL to gid)
            add(ResolveLayer.GROUP_GLOBAL to 0L)
            if (gid != null) {
                add(ResolveLayer.ROLE_LOCAL to gid)
                add(ResolveLayer.ROLE_GLOBAL to 0L)
            }
            if (gid != null) add(ResolveLayer.DEFAULT_LOCAL to gid)
            add(ResolveLayer.DEFAULT_GLOBAL to 0L)
        }

        for ((layer, scope) in layers) {
            val hits = when (layer) {
                ResolveLayer.USER_LOCAL, ResolveLayer.USER_GLOBAL ->
                    collectUserHits(snapshot, qq, normalized, scope, now)

                ResolveLayer.GROUP_LOCAL, ResolveLayer.GROUP_GLOBAL ->
                    collectGroupHits(snapshot, groupClosure, normalized, scope, now)

                ResolveLayer.ROLE_LOCAL, ResolveLayer.ROLE_GLOBAL ->
                    collectGroupHits(snapshot, roleClosure, normalized, scope, now)

                ResolveLayer.DEFAULT_LOCAL, ResolveLayer.DEFAULT_GLOBAL ->
                    collectGroupHits(snapshot, defaultClosure, normalized, scope, now)
            }
            if (hits.isEmpty()) continue
            val sorted = hits.sortedWith(HIT_ORDER)
            val best = sorted.first()
            // 与最优候选同距离/同具体度/同权重的并列组，值不一致时 FALSE 胜
            val tied = sorted.takeWhile {
                it.distance == best.distance &&
                    it.specificity == best.specificity &&
                    it.weight == best.weight
            }
            val value = if (tied.map { it.value }.distinct().size > 1) false else best.value
            return CheckTrace(
                node = normalized,
                result = Tristate.fromBoolean(value),
                superuser = false,
                decidedBy = best.toTrace(layer, scope),
                candidates = if (collectTrace) sorted.map { it.toTrace(layer, scope) } else emptyList(),
            )
        }

        return CheckTrace(normalized, Tristate.UNDEFINED, superuser = false, decidedBy = null, candidates = emptyList())
    }

    // ------------------------------------------------------------------
    // 候选收集
    // ------------------------------------------------------------------

    private class Hit(
        val holder: Holder,
        val pattern: String,
        val value: Boolean,
        val distance: Int,
        val specificity: Int,
        val weight: Int,
        val via: List<String>,
    ) {
        fun toTrace(layer: ResolveLayer, scope: Long): TraceHit = TraceHit(
            layer = layer,
            holder = holder,
            scope = PermScope.ofRaw(scope),
            pattern = pattern,
            value = value,
            distance = distance,
            via = via,
        )
    }

    private val HIT_ORDER: Comparator<Hit> = compareBy<Hit> { it.distance }
        .thenByDescending { it.specificity }
        .thenByDescending { it.weight }
        .thenBy { it.pattern }
        .thenBy { it.holder.toString() }

    private fun collectUserHits(
        snapshot: Snapshot,
        qq: Long,
        node: String,
        scope: Long,
        now: Long,
    ): List<Hit> = snapshot.userNodes[qq].orEmpty()
        .filter { it.scope == scope && (it.expiresAt == null || it.expiresAt > now) }
        .filter { NodeMatcher.matches(it.node, node) }
        .map {
            Hit(
                holder = Holder.User(qq),
                pattern = NodeMatcher.normalize(it.node),
                value = it.value,
                distance = 0,
                specificity = NodeMatcher.specificity(it.node),
                weight = 0,
                via = emptyList(),
            )
        }

    private fun collectGroupHits(
        snapshot: Snapshot,
        closure: Map<String, InheritanceGraph.Node>,
        node: String,
        scope: Long,
        now: Long,
    ): List<Hit> = closure.entries.flatMap { (group, pos) ->
        snapshot.groupNodes[group].orEmpty()
            .filter { it.scope == scope && (it.expiresAt == null || it.expiresAt > now) }
            .filter { NodeMatcher.matches(it.node, node) }
            .map {
                Hit(
                    holder = Holder.Group(group),
                    pattern = NodeMatcher.normalize(it.node),
                    value = it.value,
                    distance = pos.distance,
                    specificity = NodeMatcher.specificity(it.node),
                    weight = snapshot.weightOf(group),
                    via = pos.via,
                )
            }
    }
}
