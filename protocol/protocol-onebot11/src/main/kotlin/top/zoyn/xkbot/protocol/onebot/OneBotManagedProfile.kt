package top.zoyn.xkbot.protocol.onebot

/**
 * 由运行期管理器持有的 OneBot 连接配置。accessToken 只用于创建连接，不应写入诊断快照或日志。
 */
public sealed interface OneBotManagedProfile {
    public val id: String
    public val name: String
    public val accessToken: String

    public data class Forward(
        override val id: String,
        override val name: String,
        public val url: String,
        override val accessToken: String,
    ) : OneBotManagedProfile

    public data class Reverse(
        override val id: String,
        override val name: String,
        public val host: String,
        public val port: Int,
        public val path: String,
        override val accessToken: String,
    ) : OneBotManagedProfile
}
