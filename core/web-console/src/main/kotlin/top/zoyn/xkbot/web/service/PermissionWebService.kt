package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * 单条节点的 DTO。
 *
 * @property key 节点 key（如 `xkbot.admin`）
 * @property value true / false
 * @property contexts 上下文键值；空 map 表示全局，否则只有 `qq-group`
 * @property expiry 临时节点的到期时刻（epoch 毫秒）；null 表示永久
 */
@Serializable
public data class NodeRowDto(
    val key: String,
    val value: Boolean,
    val contexts: Map<String, String> = emptyMap(),
    val expiry: Long? = null,
)

/**
 * 用户概要。
 *
 * @property qq 用户 QQ 号
 * @property primaryGroup 全局加入的组里权重最高的一个；一个都没有时为 `default`
 */
@Serializable
public data class PermissionUserDto(
    val qq: Long,
    val primaryGroup: String?,
)

/**
 * 继承（父组）行的 DTO。
 *
 * @property groupName 父组名（不含 `group.` 前缀）
 * @property value 通常 true；false 表示显式拒绝继承（少见）
 * @property contexts 上下文键值；空 map 表示全局，否则只有 `qq-group`
 * @property expiry 临时继承的到期时刻（epoch 毫秒）；null 表示永久
 */
@Serializable
public data class InheritanceRowDto(
    val groupName: String,
    val value: Boolean = true,
    val contexts: Map<String, String> = emptyMap(),
    val expiry: Long? = null,
)

@Serializable
public data class PermissionGroupDto(
    val name: String,
    val displayName: String = name,
    val weight: Int = 0,
    /** 内置组（default / qq.member / qq.admin / qq.owner）：不可删除、不能当父组。 */
    val builtin: Boolean = false,
)

/** 写操作结果，沿用插件路由的 ok/message 模式。 */
@Serializable
public data class PermissionActionResult(
    val ok: Boolean,
    val message: String,
)

/**
 * 权限提供者状态：让前端判断"权限页是否可用"。
 */
@Serializable
public data class PermissionStatusDto(
    /** 当前激活的 provider id（`xkperm` / `noop`）。 */
    val provider: String,
    /** 是否支持完整的 Web 管理（provider 提供 PermissionAdmin 时为 true）。 */
    val available: Boolean,
)

/**
 * 写节点请求 body。
 *
 * `value`：`"TRUE"` / `"FALSE"` / `"UNDEFINED"`，UNDEFINED 等价于 unset。
 * `contexts`：只允许 `qq-group`（群号）；出现其他键会被拒绝。
 * `expiry`：到期时刻（epoch 毫秒），null 表示永久。
 */
@Serializable
public data class SetNodeRequest(
    val node: String,
    val value: String,
    val contexts: Map<String, String> = emptyMap(),
    val expiry: Long? = null,
)

/**
 * 设置（加入 / 解除）继承请求 body。
 *
 * `add=true` → 加入父组；`add=false` → 解除继承。
 */
@Serializable
public data class SetInheritanceRequest(
    val parent: String,
    val add: Boolean,
    val contexts: Map<String, String> = emptyMap(),
    val expiry: Long? = null,
)

/** 创建组请求。 */
@Serializable
public data class CreateGroupRequest(
    val name: String,
    val displayName: String? = null,
    val weight: Int? = null,
)

/** 修改组请求（字段为 null 表示不改）。 */
@Serializable
public data class UpdateGroupRequest(
    val displayName: String? = null,
    val weight: Int? = null,
)

/**
 * 判定解释请求。
 *
 * @property qq 被判定用户
 * @property groupId 群作用域；null 表示不指定（按全局 + 无群身份）
 * @property role `owner` / `admin` / `member`；null 或未知按 member
 * @property node 要判定的节点
 */
@Serializable
public data class CheckRequest(
    val qq: Long,
    val groupId: Long? = null,
    val role: String? = null,
    val node: String,
)

/** 判定过程中的一条候选。 */
@Serializable
public data class CheckCandidateDto(
    val layer: String,
    val holder: String,
    val scope: String,
    val pattern: String,
    val value: Boolean,
    val distance: Int,
    val via: List<String> = emptyList(),
)

/**
 * 判定解释结果。
 *
 * @property result provider 的原始三态：`TRUE` / `FALSE` / `UNDEFINED`
 * @property finalAllowed 结合插件声明默认值后的最终结果（前端只看这个）
 */
@Serializable
public data class CheckResultDto(
    val node: String,
    val result: String,
    val finalAllowed: Boolean,
    val superuser: Boolean,
    val decidedBy: CheckCandidateDto? = null,
    val candidates: List<CheckCandidateDto> = emptyList(),
)

/**
 * Web 控制台权限管理服务。所有操作通过 lambda 注入，避免 web-console 反向依赖
 * permission 实现模块。
 *
 * Lambda 全 null 时（noop / provider 不提供 admin）：
 * - [available] 返回 false，前端据此屏蔽页面
 * - 写操作返回 `ok=false, message="当前权限提供者不支持…"` 兜底
 */
public class PermissionWebService(
    private val statusProvider: () -> PermissionStatusDto,
    private val listUserNodesAction: (suspend (qq: Long) -> List<NodeRowDto>)? = null,
    private val listGroupsAction: (suspend () -> List<PermissionGroupDto>)? = null,
    private val listGroupNodesAction: (suspend (group: String) -> List<NodeRowDto>)? = null,
    private val setUserNodeAction: (suspend (qq: Long, req: SetNodeRequest) -> PermissionActionResult)? = null,
    private val setGroupNodeAction: (suspend (group: String, req: SetNodeRequest) -> PermissionActionResult)? = null,
    private val listUserInheritanceAction: (suspend (qq: Long) -> List<InheritanceRowDto>)? = null,
    private val listGroupInheritanceAction: (suspend (group: String) -> List<InheritanceRowDto>)? = null,
    private val setUserInheritanceAction:
    (suspend (qq: Long, req: SetInheritanceRequest) -> PermissionActionResult)? = null,
    private val setGroupInheritanceAction:
    (suspend (group: String, req: SetInheritanceRequest) -> PermissionActionResult)? = null,
    private val getUserPrimaryGroupAction: (suspend (qq: Long) -> String?)? = null,
    private val createGroupAction: (suspend (req: CreateGroupRequest) -> PermissionActionResult)? = null,
    private val updateGroupAction:
    (suspend (group: String, req: UpdateGroupRequest) -> PermissionActionResult)? = null,
    private val deleteGroupAction: (suspend (group: String) -> PermissionActionResult)? = null,
    private val groupMembersAction: (suspend (group: String) -> List<InheritanceRowDto>)? = null,
    private val checkAction: (suspend (req: CheckRequest) -> CheckResultDto)? = null,
) {
    public fun status(): PermissionStatusDto = statusProvider()

    public suspend fun getUser(qq: Long): PermissionUserDto =
        PermissionUserDto(qq = qq, primaryGroup = getUserPrimaryGroupAction?.invoke(qq) ?: "default")

    public suspend fun listUserNodes(qq: Long): List<NodeRowDto> =
        listUserNodesAction?.invoke(qq) ?: emptyList()

    public suspend fun listGroups(): List<PermissionGroupDto> =
        listGroupsAction?.invoke() ?: emptyList()

    public suspend fun listGroupNodes(group: String): List<NodeRowDto> =
        listGroupNodesAction?.invoke(group) ?: emptyList()

    public suspend fun setUserNode(qq: Long, req: SetNodeRequest): PermissionActionResult {
        validateContexts(req.contexts)?.let { return it }
        return setUserNodeAction?.invoke(qq, req) ?: unsupported("节点编辑")
    }

    public suspend fun setGroupNode(group: String, req: SetNodeRequest): PermissionActionResult {
        validateContexts(req.contexts)?.let { return it }
        return setGroupNodeAction?.invoke(group, req) ?: unsupported("节点编辑")
    }

    public suspend fun listUserInheritance(qq: Long): List<InheritanceRowDto> =
        listUserInheritanceAction?.invoke(qq) ?: emptyList()

    public suspend fun listGroupInheritance(group: String): List<InheritanceRowDto> =
        listGroupInheritanceAction?.invoke(group) ?: emptyList()

    public suspend fun setUserInheritance(qq: Long, req: SetInheritanceRequest): PermissionActionResult {
        validateContexts(req.contexts)?.let { return it }
        return setUserInheritanceAction?.invoke(qq, req) ?: unsupported("继承编辑")
    }

    public suspend fun setGroupInheritance(group: String, req: SetInheritanceRequest): PermissionActionResult {
        validateContexts(req.contexts)?.let { return it }
        return setGroupInheritanceAction?.invoke(group, req) ?: unsupported("继承编辑")
    }

    public suspend fun createGroup(req: CreateGroupRequest): PermissionActionResult =
        createGroupAction?.invoke(req) ?: unsupported("组管理")

    public suspend fun updateGroup(group: String, req: UpdateGroupRequest): PermissionActionResult =
        updateGroupAction?.invoke(group, req) ?: unsupported("组管理")

    public suspend fun deleteGroup(group: String): PermissionActionResult =
        deleteGroupAction?.invoke(group) ?: unsupported("组管理")

    public suspend fun groupMembers(group: String): List<InheritanceRowDto> =
        groupMembersAction?.invoke(group) ?: emptyList()

    public suspend fun check(req: CheckRequest): CheckResultDto? = checkAction?.invoke(req)

    /** 只允许 `qq-group` 作用域；其他键直接拒绝（xkperm 没有别的上下文键）。 */
    private fun validateContexts(contexts: Map<String, String>): PermissionActionResult? {
        val unknown = contexts.keys.filter { it != "qq-group" }
        if (unknown.isEmpty()) return null
        return PermissionActionResult(
            ok = false,
            message = "xkperm 只支持 qq-group 作用域，不支持：${unknown.joinToString()}",
        )
    }

    private fun unsupported(what: String): PermissionActionResult =
        PermissionActionResult(false, "当前权限提供者不支持$what（permission.provider 请设为 xkperm）")
}
