package top.zoyn.xkbot.api.command

/**
 * 由 `user()` ArgumentType 解析出的对象。
 *
 * 来源可能是: 
 * - 消息中的 `[CQ:at,qq=...]` 段（占位符路径，[nickname] 缺省）
 * - 字面 `@123456` / `123456`（[nickname] 缺省）
 *
 * 由具体实现决定是否填充 [nickname]；首版仅承载 [qq]。
 */
public data class QQUser(
    public val qq: Long,
    public val nickname: String? = null,
)
