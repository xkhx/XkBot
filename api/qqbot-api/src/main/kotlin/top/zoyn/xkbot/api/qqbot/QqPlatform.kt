package top.zoyn.xkbot.api.qqbot

/**
 * QQ 官方 Bot 协议的公共常量。
 *
 * 与 OneBot 协议并存时，通过 [Bot.platform][top.zoyn.xkbot.api.bot.Bot.platform] 区分：
 * OneBot 侧为 `onebot11`，官方 Bot 侧为 [PLATFORM]。
 */
public object QqPlatform {
    /** 官方 Bot 的机器人平台标识。 */
    public const val PLATFORM: String = "qq-official"

    /** 群与单聊事件（`GROUP_AND_C2C_EVENT`）。 */
    public const val INTENT_GROUP_AND_C2C: Int = 1 shl 25

    /** 按钮等互动事件（`INTERACTION`）。 */
    public const val INTENT_INTERACTION: Int = 1 shl 26

    /** 群成员进退群与入群申请事件（`GROUP_MEMBER_EVENT`）。 */
    public const val INTENT_GROUP_MEMBER: Int = 1 shl 24

    /** 用户/群 ID 的映射起点：用户从 1e12、群从 2e12 起，避免与真实 QQ 号/群号重叠。 */
    public const val USER_ID_BASE: Long = 1_000_000_000_000L
    public const val GROUP_ID_BASE: Long = 2_000_000_000_000L
}
