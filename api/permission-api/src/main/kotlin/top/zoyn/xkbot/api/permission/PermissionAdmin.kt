package top.zoyn.xkbot.api.permission

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 作用域：全局或某个 QQ 群。
 *
 * 存储层用 `Long` 表示（`0` = 全局，群号为作用域），[raw] 给出这个映射。
 */
@Serializable
public sealed interface PermScope {

    @Serializable
    @SerialName("global")
    public data object Global : PermScope

    @Serializable
    @SerialName("qq-group")
    public data class QqGroup(public val groupId: Long) : PermScope

    public companion object {
        /** 存储表示：`0` 表示全局，正数表示群号。 */
        public fun ofRaw(raw: Long): PermScope = if (raw == 0L) Global else QqGroup(raw)

        public fun ofGroup(groupId: Long): PermScope = if (groupId == 0L) Global else QqGroup(groupId)
    }
}

/** [PermScope] 的存储表示（`0` = 全局）。 */
public fun PermScope.raw(): Long = when (this) {
    PermScope.Global -> 0L
    is PermScope.QqGroup -> groupId
}

/** 权限持有者：QQ 用户或权限组。 */
public sealed interface Holder {
    public data class User(public val qq: Long) : Holder
    public data class Group(public val name: String) : Holder
}

/** 一条节点授权记录。 */
public data class NodeEntry(
    public val holder: Holder,
    public val node: String,
    public val value: Boolean,
    public val scope: PermScope,
    public val expiresAt: Long?,
    public val createdAt: Long,
    public val createdBy: Long?,
)

/** 一条继承（父组）记录。 */
public data class ParentEntry(
    public val holder: Holder,
    public val group: String,
    public val scope: PermScope,
    public val expiresAt: Long?,
    public val createdAt: Long,
    public val createdBy: Long?,
)

/** 判定层次，从高到低。 */
public enum class ResolveLayer {
    USER_LOCAL,
    USER_GLOBAL,
    GROUP_LOCAL,
    GROUP_GLOBAL,
    ROLE_LOCAL,
    ROLE_GLOBAL,
    DEFAULT_LOCAL,
    DEFAULT_GLOBAL,
}

/** 判定过程中命中的一条候选。 */
public data class TraceHit(
    public val layer: ResolveLayer,
    public val holder: Holder,
    public val scope: PermScope,
    public val pattern: String,
    public val value: Boolean,
    public val distance: Int,
    /** 继承路径，例如 `["vip", "base"]`；用户自身节点为空列表。 */
    public val via: List<String>,
)

/** 一次判定（含解释）的结果。 */
public data class CheckTrace(
    public val node: String,
    public val result: Tristate,
    public val superuser: Boolean,
    /** 真正决定结果的候选；超级管理员或 `UNDEFINED` 时为 null。 */
    public val decidedBy: TraceHit?,
    /** 决定层内的全部候选，按优先级排序。 */
    public val candidates: List<TraceHit>,
)

/** 管理操作的业务错误：参数非法、组不存在、成环等，消息可直接展示给用户。 */
public class PermissionAdminException(message: String) : RuntimeException(message)

/**
 * 权限写操作接口。
 *
 * 只有支持管理能力的 Provider 才会提供实现（`PermissionProvider.admin()` 返回非 null）。
 * 所有写操作都应校验参数并抛 [PermissionAdminException]，不做「静默忽略」。
 */
public interface PermissionAdmin {

    /** 列出节点授权；`scope = null` 表示所有作用域。 */
    public suspend fun listNodes(holder: Holder, scope: PermScope? = null): List<NodeEntry>

    public suspend fun setNode(
        holder: Holder,
        node: String,
        value: Boolean,
        scope: PermScope = PermScope.Global,
        expiresAt: Long? = null,
        operator: Long? = null,
    )

    public suspend fun unsetNode(
        holder: Holder,
        node: String,
        scope: PermScope = PermScope.Global,
        operator: Long? = null,
    ): Boolean

    /** 列出继承的父组；`scope = null` 表示所有作用域。 */
    public suspend fun listParents(holder: Holder, scope: PermScope? = null): List<ParentEntry>

    public suspend fun addParent(
        holder: Holder,
        group: String,
        scope: PermScope = PermScope.Global,
        expiresAt: Long? = null,
        operator: Long? = null,
    )

    public suspend fun removeParent(
        holder: Holder,
        group: String,
        scope: PermScope = PermScope.Global,
        operator: Long? = null,
    ): Boolean

    /** 直接加入该组的用户与组（不含身份组的隐式成员）。 */
    public suspend fun members(group: String): List<ParentEntry>

    public suspend fun groups(): List<PermissionGroup>

    public suspend fun createGroup(name: String, displayName: String = name, weight: Int = 0, operator: Long? = null)

    public suspend fun updateGroup(name: String, displayName: String? = null, weight: Int? = null, operator: Long? = null)

    public suspend fun deleteGroup(name: String, operator: Long? = null): Boolean

    /** 完整解释一次判定（含候选与继承路径），供 `/perm check` 与 Web 使用。 */
    public suspend fun explain(qq: Long, groupId: Long?, role: GroupRole, node: String): CheckTrace
}
