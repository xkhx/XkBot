package top.zoyn.xkbot.samples.echo

/**
 * echo 插件配置。首次启动时框架会把默认值渲染为 HOCON 写入 `plugins/echo/config.conf`。
 *
 * 字段标注 `@Config` 后由框架自动注入 + 热重载。
 */
public data class EchoConfig(
    /** 群聊关键词触发时的问候语。 */
    val greeting: String = "你好，我是 XkBot 示例插件。",
    /** 心跳日志间隔（秒）。设为 0 关闭心跳。 */
    val heartbeatIntervalSeconds: Int = 60,
    /** /echo say 命令的前缀（拼在回显内容前面）。 */
    val sayPrefix: String = "[Echo] ",
)
