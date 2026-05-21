package top.zoyn.xkbot.permission.luckperms

import top.zoyn.xkbot.api.permission.ContextSet
import top.zoyn.xkbot.api.permission.GroupMemberSubject
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * 把 [PermissionSubject] / 上下文映射到 LuckPerms 可识别的 UUID + ContextSet。
 *
 * 该类无 LP 依赖，纯映射逻辑，方便单元测试。
 *
 * 上下文派生策略（C-2 起）: 
 * - 调用方（如 [top.zoyn.xkbot.api.command.MessageCommandSource]）通过 `defaultContext` 已经把
 *   `bot=<id> / channel=group/private / qq-group=<gid>` 写进 base ctx；本 mapper 原样透传。
 * - 如果 base 里没有 `qq-group` 但 subject 是 [GroupMemberSubject]，自动补一条
 *   `qq-group=<subject.groupId>`，作为兜底（直接走 `provider.check(subject, node)` 不走命令路径时
 *   仍能拿到上下文）。
 * - base 里已有 `qq-group` 则尊重之，不覆盖（用户显式 ctx 优先）。
 */
public class LuckPermsSubjectMapper(
    public val userUuidPrefix: String = "xkbot:qq-user:",
    public val groupContextKey: String = "qq-group",
) {

    public fun uuidOf(qq: Long): UUID = UUID.nameUUIDFromBytes(
        (userUuidPrefix + qq).toByteArray(StandardCharsets.UTF_8)
    )

    public fun uuidOf(subject: PermissionSubject): UUID = uuidOf(subject.userId)

    public fun contextsOf(subject: PermissionSubject, base: ContextSet = ContextSet.EMPTY): ContextSet {
        val baseHasGroup = base.entries.any { it.first == groupContextKey }
        return when (subject) {
            is UserSubject -> base
            is GroupMemberSubject ->
                if (baseHasGroup) base
                else base.with(groupContextKey, subject.groupId.toString())
        }
    }
}
