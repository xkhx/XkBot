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
 */
public class LuckPermsSubjectMapper(
    public val userUuidPrefix: String = "xkbot:qq-user:",
    public val groupContextKey: String = "qq-group",
) {

    public fun uuidOf(qq: Long): UUID = UUID.nameUUIDFromBytes(
        (userUuidPrefix + qq).toByteArray(StandardCharsets.UTF_8)
    )

    public fun uuidOf(subject: PermissionSubject): UUID = uuidOf(subject.userId)

    public fun contextsOf(subject: PermissionSubject, base: ContextSet = ContextSet.EMPTY): ContextSet =
        when (subject) {
            is UserSubject -> base
            is GroupMemberSubject -> base.with(groupContextKey, subject.groupId.toString())
        }
}
