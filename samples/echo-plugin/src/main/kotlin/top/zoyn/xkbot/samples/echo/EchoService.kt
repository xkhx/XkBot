package top.zoyn.xkbot.samples.echo

/**
 * 跨插件服务示例。其他插件可通过 `context.services.getService(EchoService::class)` 获取。
 */
public interface EchoService {
    /** 获取当前配置的问候语。 */
    public fun getGreeting(): String

    /** 获取 /ping 被调用的累计次数。 */
    public suspend fun getPingCount(): Long
}
