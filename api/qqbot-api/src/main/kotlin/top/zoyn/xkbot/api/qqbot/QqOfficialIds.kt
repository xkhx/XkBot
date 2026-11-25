package top.zoyn.xkbot.api.qqbot

/**
 * openid 映射到的 ID 种类。
 *
 * 官方 Bot 只下发字符串 openid，而框架内部所有事件、权限、冷却都以 `Long` 为单位，
 * 因此需要把 openid 稳定映射成一个数字 ID。用户和群各自独立编号。
 */
public enum class QqIdKind {
    USER,
    GROUP,
}

/**
 * 一条 openid 映射记录。
 *
 * @property appId 所属机器人 AppID（openid 按机器人隔离，必须参与唯一键）
 * @property kind 用户或群
 * @property openId 官方下发的 openid
 * @property mappedId 框架内使用的数字 ID
 * @property unionOpenId 跨应用统一 openid，官方可能不下发
 * @property nickname 最近一次见到的昵称
 * @property firstSeen 首次出现时间（毫秒）
 * @property lastSeen 最近一次出现时间（毫秒）
 */
public data class QqIdRecord(
    public val appId: String,
    public val kind: QqIdKind,
    public val openId: String,
    public val mappedId: Long,
    public val unionOpenId: String? = null,
    public val nickname: String? = null,
    public val firstSeen: Long = 0L,
    public val lastSeen: Long = 0L,
)

/**
 * openid 映射的持久化接口。
 *
 * 实现由宿主提供（`app` 模块基于现有数据源给出 JDBC 实现），协议层只依赖该接口。
 * 实现必须保证：同一个 `(appId, kind, openId)` 在任何时候都得到同一个 [QqIdRecord.mappedId]。
 */
public interface QqIdStore {

    /** 按 openid 查询；未分配过返回 null。 */
    public suspend fun get(appId: String, kind: QqIdKind, openId: String): QqIdRecord?

    /** 按映射后的数字 ID 反查；未分配过返回 null。 */
    public suspend fun getByMappedId(appId: String, kind: QqIdKind, mappedId: Long): QqIdRecord?

    /**
     * 分配或刷新一条映射。
     *
     * 已存在时只更新 [unionOpenId] / [nickname] / `lastSeen`，不会改变 `mappedId`。
     */
    public suspend fun upsert(
        appId: String,
        kind: QqIdKind,
        openId: String,
        unionOpenId: String? = null,
        nickname: String? = null,
    ): QqIdRecord

    /** 列出某个机器人下的映射记录，最近活跃的排在前面。 */
    public suspend fun list(appId: String, kind: QqIdKind, limit: Int = 50): List<QqIdRecord>
}

/**
 * 插件可用的 openid 查询服务，注册在 `context.services` 中。
 *
 * @see QqIdStore
 */
public interface QqOfficialIds {

    /** 数字用户 ID → openid；未知返回 null。 */
    public suspend fun openIdOf(botId: Long, userId: Long): String?

    /** 数字群 ID → 群 openid；未知返回 null。 */
    public suspend fun groupOpenIdOf(botId: Long, groupId: Long): String?

    /** 数字用户 ID → 跨应用统一 openid；官方未下发时为 null。 */
    public suspend fun unionOpenIdOf(botId: Long, userId: Long): String?

    /** openid → 数字用户 ID；首次见到时会分配。 */
    public suspend fun userIdOf(botId: Long, openId: String): Long?

    /** 群 openid → 数字群 ID；首次见到时会分配。 */
    public suspend fun groupIdOf(botId: Long, openId: String): Long?

    /** 用户的最近已知昵称；未知返回 null。 */
    public suspend fun nicknameOf(botId: Long, userId: Long): String?
}
