package top.zoyn.xkbot.permission.xkperm

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.GroupRole
import top.zoyn.xkbot.api.permission.Holder
import top.zoyn.xkbot.api.permission.NodeEntry
import top.zoyn.xkbot.api.permission.ParentEntry
import top.zoyn.xkbot.api.permission.PermScope
import top.zoyn.xkbot.api.permission.PermissionAdmin
import top.zoyn.xkbot.api.permission.PermissionAdminException
import top.zoyn.xkbot.api.permission.PermissionGroup
import top.zoyn.xkbot.api.permission.raw

/**
 * xkperm 的写操作实现。
 *
 * 所有校验都抛 [PermissionAdminException]（中文消息，可直接回给用户）；
 * 写成功后由 [onChanged] 重建快照、清判定缓存并发布事件。
 */
internal class XkPermAdmin(
    private val store: XkPermStore,
    private val clock: () -> Long,
    private val snapshot: () -> Snapshot,
    private val onChanged: suspend (Kind, Holder, Long, String?, Boolean?, String?, Long?) -> Unit,
    /** 超级管理员集合（判定解释要跟真实判定结果一致，不能漏掉这一层）。 */
    private val superusers: () -> Set<Long> = { emptySet() },
) : PermissionAdmin {

    private val logger = LoggerFactory.getLogger(XkPermAdmin::class.java)

    private val groupNamePattern = Regex("^[a-z0-9_][a-z0-9_.-]{0,63}$")

    // ------------------------------------------------------------------
    // 节点
    // ------------------------------------------------------------------

    override suspend fun listNodes(holder: Holder, scope: PermScope?): List<NodeEntry> {
        val type = holderType(holder)
        val id = holderId(holder)
        val now = clock()
        val snap = snapshot()
        val rows = when (holder) {
            is Holder.User -> snap.userNodes[holder.qq].orEmpty().map { Triple(holder, it, it.scope) }
            is Holder.Group -> snap.groupNodes[holder.name].orEmpty().map { Triple(holder, it, it.scope) }
        }
        return rows
            .filter { scope == null || it.third == scope.raw() }
            .filter { row ->
                val expiresAt = row.second.expiresAt
                expiresAt == null || expiresAt > now
            }
            .map {
                NodeEntry(
                    holder = it.first,
                    node = it.second.node,
                    value = it.second.value,
                    scope = PermScope.ofRaw(it.third),
                    expiresAt = it.second.expiresAt,
                    createdAt = 0L,
                    createdBy = null,
                )
            }
            .sortedBy { it.node }
            .also { if (type.isEmpty() || id.isEmpty()) logger.debug("listNodes 空持有者") }
    }

    override suspend fun setNode(
        holder: Holder,
        node: String,
        value: Boolean,
        scope: PermScope,
        expiresAt: Long?,
        operator: Long?,
    ) {
        val normalized = requireValidNode(node)
        requireHolderExists(holder)
        requireExpiry(expiresAt)
        val now = clock()
        store.setNode(holderType(holder), holderId(holder), scope.raw(), normalized, value, expiresAt, now, operator)
        onChanged(Kind.NODE_SET, holder, scope.raw(), normalized, value, null, operator)
    }

    override suspend fun unsetNode(holder: Holder, node: String, scope: PermScope, operator: Long?): Boolean {
        val normalized = NodeMatcher.normalize(node)
        val removed = store.unsetNode(holderType(holder), holderId(holder), scope.raw(), normalized)
        if (removed) onChanged(Kind.NODE_UNSET, holder, scope.raw(), normalized, null, null, operator)
        return removed
    }

    // ------------------------------------------------------------------
    // 继承
    // ------------------------------------------------------------------

    override suspend fun listParents(holder: Holder, scope: PermScope?): List<ParentEntry> {
        val now = clock()
        val snap = snapshot()
        val rows = when (holder) {
            is Holder.User -> snap.userParents[holder.qq].orEmpty()
            is Holder.Group -> snap.groupParents[holder.name].orEmpty()
        }
        return rows
            .filter { scope == null || it.scope == scope.raw() }
            .filter { it.expiresAt == null || it.expiresAt > now }
            .map {
                ParentEntry(
                    holder = holder,
                    group = it.group,
                    scope = PermScope.ofRaw(it.scope),
                    expiresAt = it.expiresAt,
                    createdAt = 0L,
                    createdBy = null,
                )
            }
            .sortedBy { it.group }
    }

    override suspend fun addParent(
        holder: Holder,
        group: String,
        scope: PermScope,
        expiresAt: Long?,
        operator: Long?,
    ) {
        val target = group.trim().lowercase()
        requireGroupExists(target)
        if (target in XkPermStore.BUILTIN_GROUPS) {
            throw PermissionAdminException("内置组自动生效，无需手动加入：$target")
        }
        if (holder is Holder.Group && scope != PermScope.Global) {
            throw PermissionAdminException("组之间的继承只能是全局的")
        }
        requireExpiry(expiresAt)
        if (holder is Holder.Group) {
            val parents = snapshot().groupParents
            val cycle = InheritanceGraph.hasCycle(holder.name) { name ->
                if (name == holder.name) parents[name].orEmpty().map { it.group } + target
                else parents[name].orEmpty().map { it.group }
            }
            if (cycle) throw PermissionAdminException("会形成循环继承：${holder.name} → $target")
        }
        val now = clock()
        store.addParent(holderType(holder), holderId(holder), target, scope.raw(), expiresAt, now, operator)
        onChanged(Kind.PARENT_ADD, holder, scope.raw(), null, null, target, operator)
    }

    override suspend fun removeParent(
        holder: Holder,
        group: String,
        scope: PermScope,
        operator: Long?,
    ): Boolean {
        val removed = store.removeParent(holderType(holder), holderId(holder), group.trim().lowercase(), scope.raw())
        if (removed) onChanged(Kind.PARENT_REMOVE, holder, scope.raw(), null, null, group, operator)
        return removed
    }

    override suspend fun members(group: String): List<ParentEntry> {
        val snap = snapshot()
        val now = clock()
        val fromUsers = snap.userParents.entries
            .filter { it.value.any { row -> row.group == group && (row.expiresAt == null || row.expiresAt > now) } }
            .map { Holder.User(it.key) }
        val fromGroups = snap.groupParents.entries
            .filter { it.value.any { row -> row.group == group && (row.expiresAt == null || row.expiresAt > now) } }
            .map { Holder.Group(it.key) }
        return (fromUsers + fromGroups).mapNotNull { holder ->
            val row = when (holder) {
                is Holder.User -> snap.userParents[holder.qq].orEmpty().firstOrNull { it.group == group }
                is Holder.Group -> snap.groupParents[holder.name].orEmpty().firstOrNull { it.group == group }
            } ?: return@mapNotNull null
            ParentEntry(holder, group, PermScope.ofRaw(row.scope), row.expiresAt, 0L, null)
        }
    }

    // ------------------------------------------------------------------
    // 组
    // ------------------------------------------------------------------

    override suspend fun groups(): List<PermissionGroup> =
        snapshot().groups.values.sortedWith(compareBy({ it.builtin.not() }, { -it.weight }, { it.name }))

    override suspend fun createGroup(name: String, displayName: String, weight: Int, operator: Long?) {
        val normalized = name.trim().lowercase()
        if (!groupNamePattern.matches(normalized)) {
            throw PermissionAdminException("权限组名不合法（小写字母/数字/下划线开头，允许 . -，最长 64）：$name")
        }
        if (normalized == "list") throw PermissionAdminException("组名 list 与命令字面量冲突，请换一个")
        if (normalized.startsWith("qq.")) {
            throw PermissionAdminException("qq. 前缀为内置组保留，请换一个组名")
        }
        if (snapshot().groups.containsKey(normalized)) {
            throw PermissionAdminException("权限组已存在：$normalized")
        }
        store.createGroup(normalized, displayName.ifBlank { normalized }, weight, clock())
        onChanged(Kind.GROUP_CREATE, Holder.Group(normalized), 0L, null, null, null, operator)
    }

    override suspend fun updateGroup(name: String, displayName: String?, weight: Int?, operator: Long?) {
        val normalized = name.trim().lowercase()
        requireGroupExists(normalized)
        store.updateGroup(normalized, displayName, weight)
        onChanged(Kind.GROUP_UPDATE, Holder.Group(normalized), 0L, null, null, null, operator)
    }

    override suspend fun deleteGroup(name: String, operator: Long?): Boolean {
        val normalized = name.trim().lowercase()
        val group = snapshot().groups[normalized]
            ?: throw PermissionAdminException("权限组不存在：$normalized")
        if (group.builtin || normalized in XkPermStore.BUILTIN_GROUPS) {
            throw PermissionAdminException("内置组不可删除：$normalized")
        }
        val removed = store.deleteGroup(normalized)
        if (removed) onChanged(Kind.GROUP_DELETE, Holder.Group(normalized), 0L, null, null, null, operator)
        return removed
    }

    override suspend fun explain(qq: Long, groupId: Long?, role: GroupRole, node: String): top.zoyn.xkbot.api.permission.CheckTrace =
        Resolver.explain(snapshot(), superusers(), qq, groupId, role, node, clock())

    // ------------------------------------------------------------------
    // 校验
    // ------------------------------------------------------------------

    private fun requireValidNode(node: String): String {
        val normalized = NodeMatcher.normalize(node)
        if (!NodeMatcher.isValid(normalized)) {
            throw PermissionAdminException("权限节点格式不正确：$node")
        }
        return normalized
    }

    private suspend fun requireGroupExists(name: String) {
        if (!snapshot().groups.containsKey(name)) throw PermissionAdminException("权限组不存在：$name")
    }

    private fun requireHolderExists(holder: Holder) {
        if (holder is Holder.Group && !snapshot().groups.containsKey(holder.name)) {
            throw PermissionAdminException("权限组不存在：${holder.name}")
        }
    }

    private fun requireExpiry(expiresAt: Long?) {
        if (expiresAt != null && expiresAt <= clock()) {
            throw PermissionAdminException("过期时间必须晚于当前时间")
        }
    }

    private fun holderType(holder: Holder): String = when (holder) {
        is Holder.User -> HolderTypeCode.USER
        is Holder.Group -> HolderTypeCode.GROUP
    }

    private fun holderId(holder: Holder): String = when (holder) {
        is Holder.User -> holder.qq.toString()
        is Holder.Group -> holder.name
    }

    /** 写操作种类，与 `PermissionChangedEvent.Kind` 对齐。 */
    internal enum class Kind {
        NODE_SET,
        NODE_UNSET,
        PARENT_ADD,
        PARENT_REMOVE,
        GROUP_CREATE,
        GROUP_UPDATE,
        GROUP_DELETE,
        EXPIRED,
    }
}
