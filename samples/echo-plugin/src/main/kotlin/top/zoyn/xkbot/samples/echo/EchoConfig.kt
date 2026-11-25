package top.zoyn.xkbot.samples.echo

import top.zoyn.xkbot.api.config.WebField

/**
 * echo 插件配置。首次启动时框架会把默认值渲染为 HOCON 写入 `plugins/echo/config.conf`。
 *
 * 字段标注 `@Config` 后由框架自动注入 + 热重载。`@WebField` 补充 Web 控制台配置表单
 * （`/p/echo/_about` 与页面里的 `configForm()`）的标签和说明。
 */
public data class EchoConfig(
    /** 群聊关键词触发时的问候语。 */
    @WebField(label = "问候语", help = "群聊里出现「你好小K」时回复的内容", order = 1, multiline = true)
    val greeting: String = "你好，我是 XkBot 示例插件。",
    /** 心跳日志间隔（秒）。设为 0 关闭心跳。 */
    @WebField(label = "心跳间隔（秒）", help = "0 表示关闭心跳日志；修改后重载插件生效", order = 3)
    val heartbeatIntervalSeconds: Int = 60,
    /** /echo say 命令的前缀（拼在回显内容前面）。 */
    @WebField(label = "回显前缀", help = "/echo say 的回复前缀", order = 2)
    val sayPrefix: String = "[Echo] ",
)
