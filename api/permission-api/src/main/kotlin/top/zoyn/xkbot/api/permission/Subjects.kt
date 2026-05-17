package top.zoyn.xkbot.api.permission

import kotlinx.serialization.Serializable

/** 三态布尔。LuckPerms 与命令系统都用这个语义。 */
public enum class Tristate {
    TRUE, FALSE, UNDEFINED;

    public fun toBooleanOrDefault(default: Boolean): Boolean = when (this) {
        TRUE -> true
        FALSE -> false
        UNDEFINED -> default
    }

    public companion object {
        public fun fromBoolean(value: Boolean?): Tristate = when (value) {
            true -> TRUE
            false -> FALSE
            null -> UNDEFINED
        }
    }
}

/**
 * LuckPerms 风格的上下文集合。例如 `(world,server)` 或自定义 `(group,123456)`。
 */
@Serializable
public data class ContextSet(
    public val entries: Set<Pair<String, String>> = emptySet(),
) {
    public fun with(key: String, value: String): ContextSet = ContextSet(entries + (key to value))
    public fun toMap(): Map<String, String> = entries.toMap()

    public companion object {
        public val EMPTY: ContextSet = ContextSet(emptySet())
    }
}

/**
 * 权限主体。
 */
public sealed interface PermissionSubject {
    public val userId: Long
}

@Serializable
public data class UserSubject(
    override val userId: Long,
) : PermissionSubject

@Serializable
public data class GroupMemberSubject(
    public val groupId: Long,
    override val userId: Long,
) : PermissionSubject

/** 权限组（LuckPerms group）。 */
@Serializable
public data class PermissionGroup(
    public val name: String,
    public val displayName: String = name,
    public val weight: Int = 0,
)
