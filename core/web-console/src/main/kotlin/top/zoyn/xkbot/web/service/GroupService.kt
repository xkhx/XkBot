package top.zoyn.xkbot.web.service

import kotlinx.serialization.Serializable

/**
 * 单个群信息 DTO，对应 [top.zoyn.xkbot.api.bot.GroupInfo]。
 *
 * `botId` 由路由层填入，便于前端在多 bot 场景下区分来源。
 */
@Serializable
public data class GroupDto(
    val botId: Long,
    val groupId: Long,
    val groupName: String,
    val memberCount: Int,
    val maxMemberCount: Int,
)

/**
 * 群列表查询结果。
 *
 * - `ok`：业务是否成功（HTTP 仍 200）
 * - `message`：失败原因（成功时为空字符串）
 * - `groups`：成功时的群列表；失败时为空列表
 */
@Serializable
public data class GroupListResult(
    val ok: Boolean,
    val message: String = "",
    val groups: List<GroupDto> = emptyList(),
)

/**
 * 群列表服务。两个 lambda：
 * - [botsProvider] 列出当前已注册的 botId（前端选 bot 用）
 * - [listAction] 给定 botId 调对应 bot 的 `getGroupList`；为 null 时所有查询直接返回未启用
 *
 * 由 [WebConsoleServer] 注入，避免直接耦合 BotRegistry / BotClient。
 */
public class GroupService(
    private val botsProvider: () -> List<Long>,
    private val listAction: (suspend (botId: Long) -> GroupListResult)? = null,
) {
    public fun listBots(): List<Long> = botsProvider()

    public suspend fun list(botId: Long): GroupListResult =
        listAction?.invoke(botId) ?: GroupListResult(false, "Web 控制台未启用群列表查询")
}
