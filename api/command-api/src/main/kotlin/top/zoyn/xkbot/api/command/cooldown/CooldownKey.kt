package top.zoyn.xkbot.api.command.cooldown

import top.zoyn.xkbot.api.permission.GroupMemberSubject
import top.zoyn.xkbot.api.permission.PermissionSubject
import top.zoyn.xkbot.api.permission.UserSubject

/**
 * 冷却 key 类型，用于把 [Cooldown] 的桶按维度散开。
 *
 * 设计原则: 
 * - 仅在 [CooldownKey] 自身上扩展 [and]，不污染 `Any`。
 * - 通过 [CooldownKey.Companion] 的工厂方法构造常见 key，调用点形如 `CooldownKey.user(123)`。
 */
public sealed interface CooldownKey {
    public companion object {
        /** 按 QQ 号散开。 */
        public fun user(qq: Long): UserKey = UserKey(qq)

        /** 按群号散开（私聊场景请用 [user] 或 [string]）。 */
        public fun group(groupId: Long): GroupKey = GroupKey(groupId)

        /** 按 Bot 账号散开（多账号场景）。 */
        public fun bot(botId: Long): BotKey = BotKey(botId)

        /** 全局单桶；通常配合 [CompositeKey] 与规则名使用。 */
        public fun global(): GlobalKey = GlobalKey

        /**
         * 从 [PermissionSubject] 提取一个 key。
         * - [UserSubject] → [UserKey]
         * - [GroupMemberSubject] → 默认按 `userId` 散开；如需"同群同用户"维度请显式
         *   `CooldownKey.user(s.userId) and CooldownKey.group(s.groupId)`。
         */
        public fun subject(subject: PermissionSubject): CooldownKey = when (subject) {
            is UserSubject -> UserKey(subject.userId)
            is GroupMemberSubject -> UserKey(subject.userId) and GroupKey(subject.groupId)
        }

        /** 任意字符串 key，便于自定义维度。 */
        public fun string(value: String): StringKey = StringKey(value)
    }
}

public data class UserKey(public val qq: Long) : CooldownKey
public data class GroupKey(public val groupId: Long) : CooldownKey
public data class BotKey(public val botId: Long) : CooldownKey
public data object GlobalKey : CooldownKey
public data class StringKey(public val value: String) : CooldownKey
public data class CompositeKey(public val parts: List<CooldownKey>) : CooldownKey

/** 把多个 key 组合成 [CompositeKey]，可链式调用。 */
public infix fun CooldownKey.and(other: CooldownKey): CooldownKey = when (this) {
    is CompositeKey -> CompositeKey(parts + other)
    else -> CompositeKey(listOf(this, other))
}
