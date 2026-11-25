package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * 单条节点的 DTO，与 LP 适配层 NodeRow 同构。
 *
 * @property key 节点 key（如 `xkbot.admin`）
 * @property value true / false
 * @property contexts 上下文键值；空 map 表示全局
 * @property expiry 临时节点的到期时刻（epoch 毫秒）；null 表示永久
 */
@Serializable
public data class NodeRowDto(
    val key: String,
    val value: Boolean,
    val contexts: Map<String, String>,
    val expiry: Long? = null,
)

/**
 * 用户概要。
 *
 * @property qq 用户 QQ 号
 * @property primaryGroup LP 按 primary-group-calculation 计算出的主组；未接入 LP 或取不到时为 null
 */
@Serializable
public data class PermissionUserDto(
    val qq: Long,
    val primaryGroup: String?,
)

/**
 * 继承（父组）行的 DTO，与 LP 适配层 InheritanceRow 同构。
 *
 * @property groupName 父组名（不含 `group.` 前缀）
 * @property value 通常 true；false 表示显式拒绝继承（罕见）
 * @property contexts 上下文键值；空 map 表示全局继承
 */
@Serializable
public data class InheritanceRowDto(
    val groupName: String,
    val value: Boolean,
    val contexts: Map<String, String>,
)

@Serializable
public data class PermissionGroupDto(
    val name: String,
    val displayName: String = name,
    val weight: Int = 0,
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
    /** 当前激活的 provider id（`luckperms` / `noop`）。 */
    val provider: String,
    /** 是否支持完整的 Web 管理（仅 LP 已 attach 时为 true）。 */
    val available: Boolean,
)

/**
 * 写节点请求 body。
 *
 * `value`：`"TRUE"` / `"FALSE"` / `"UNDEFINED"`，UNDEFINED 等价于 unset。
 */
@Serializable
public data class SetNodeRequest(
    val node: String,
    val value: String,
    val contexts: Map<String, String> = emptyMap(),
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
)

/**
 * Web 控制台权限管理服务。所有操作通过 lambda 注入，避免 web-console 反向依赖
 * permission-luckperms 模块。
 *
 * Lambda 全 null 时（noop / LP attach 失败）：
 * - [available] 返回 false，前端据此屏蔽页面
 * - 写操作返回 `ok=false, message="权限提供者不支持..."` 兜底
 */
public class LuckPermsService(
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
) {
    public fun status(): PermissionStatusDto = statusProvider()

    /** 用户概要；未接入 LP 时 primaryGroup 为 null。 */
    public suspend fun getUser(qq: Long): PermissionUserDto =
        PermissionUserDto(qq = qq, primaryGroup = getUserPrimaryGroupAction?.invoke(qq))

    public suspend fun listUserNodes(qq: Long): List<NodeRowDto> =
        listUserNodesAction?.invoke(qq) ?: emptyList()

    public suspend fun listGroups(): List<PermissionGroupDto> =
        listGroupsAction?.invoke() ?: emptyList()

    public suspend fun listGroupNodes(group: String): List<NodeRowDto> =
        listGroupNodesAction?.invoke(group) ?: emptyList()

    public suspend fun setUserNode(qq: Long, req: SetNodeRequest): PermissionActionResult =
        setUserNodeAction?.invoke(qq, req)
            ?: PermissionActionResult(false, "权限提供者不支持节点编辑（请切换到 luckperms）")

    public suspend fun setGroupNode(group: String, req: SetNodeRequest): PermissionActionResult =
        setGroupNodeAction?.invoke(group, req)
            ?: PermissionActionResult(false, "权限提供者不支持节点编辑（请切换到 luckperms）")

    public suspend fun listUserInheritance(qq: Long): List<InheritanceRowDto> =
        listUserInheritanceAction?.invoke(qq) ?: emptyList()

    public suspend fun listGroupInheritance(group: String): List<InheritanceRowDto> =
        listGroupInheritanceAction?.invoke(group) ?: emptyList()

    public suspend fun setUserInheritance(qq: Long, req: SetInheritanceRequest): PermissionActionResult =
        setUserInheritanceAction?.invoke(qq, req)
            ?: PermissionActionResult(false, "权限提供者不支持继承编辑（请切换到 luckperms）")

    public suspend fun setGroupInheritance(group: String, req: SetInheritanceRequest): PermissionActionResult =
        setGroupInheritanceAction?.invoke(group, req)
            ?: PermissionActionResult(false, "权限提供者不支持继承编辑（请切换到 luckperms）")
}
