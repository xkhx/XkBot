package top.zoyn.xkbot.api.permission

import kotlinx.serialization.Serializable

/** 三态布尔：权限判定与命令系统共用的语义。 */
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
 * 权限上下文集合，例如 `(qq-group, 123456)`、`(bot, 10001)`。
 *
 * 判定只认内建约定的键（见 [PermissionContextKeys]），其余键由 Provider 自行决定是否使用。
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

/** 框架内建使用的上下文键，避免各处硬编码字符串拼错。 */
public object PermissionContextKeys {
    public const val BOT: String = "bot"
    public const val CHANNEL: String = "channel"
    /** 群号（私聊不带此键）。 */
    public const val QQ_GROUP: String = "qq-group"
    /** 群身份：`owner` / `admin` / `member`；身份未知时不写入。 */
    public const val QQ_ROLE: String = "qq-role"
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

/**
 * 群成员的权限主体：带群号与群身份。
 *
 * [role] 是新增参数；用 `@JvmOverloads` 保留旧的 `(groupId, userId)` 构造器，
 * 已编译的老插件（可能自己构造本类型）无需重编即可继续工作。
 */
@Serializable
public data class GroupMemberSubject @JvmOverloads constructor(
    public val groupId: Long,
    override val userId: Long,
    public val role: GroupRole = GroupRole.UNKNOWN,
) : PermissionSubject

/** 群内身份。`UNKNOWN` 表示协议没给出，判定时按成员处理。 */
public enum class GroupRole(public val raw: String) {
    OWNER("owner"),
    ADMIN("admin"),
    MEMBER("member"),
    UNKNOWN(""),
    ;

    public companion object {
        public fun fromRaw(raw: String?): GroupRole {
            val v = raw?.trim()?.lowercase() ?: return UNKNOWN
            if (v.isEmpty()) return UNKNOWN
            return entries.firstOrNull { it != UNKNOWN && it.raw == v } ?: UNKNOWN
        }
    }
}

/**
 * 权限组。
 *
 * [builtin] 标记内置组（`default` / `qq.member` / `qq.admin` / `qq.owner`）；
 * 同样用 `@JvmOverloads` 保留旧构造器签名。
 */
@Serializable
public data class PermissionGroup @JvmOverloads constructor(
    public val name: String,
    public val displayName: String = name,
    public val weight: Int = 0,
    public val builtin: Boolean = false,
)
