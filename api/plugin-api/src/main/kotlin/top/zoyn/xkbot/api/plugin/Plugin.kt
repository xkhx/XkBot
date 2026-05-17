package top.zoyn.xkbot.api.plugin

import org.slf4j.Logger
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.storage.StorageService
import java.nio.file.Path

/**
 * XkBot 插件入口。jar 中 `META-INF/xkbot-plugin.json` 的 `main` 必须实现该接口。
 */
public interface XkBotPlugin {
    public suspend fun onLoad(context: PluginContext): Unit = Unit
    public suspend fun onEnable(): Unit = Unit
    public suspend fun onDisable(): Unit = Unit
}

/**
 * 插件运行上下文。
 *
 * 框架在 `onLoad` 之前创建该对象，并把所有可用能力都注入进去。
 */
public interface PluginContext {
    public val description: PluginDescription
    public val dataDirectory: Path
    public val logger: Logger
    public val bot: BotClient
    public val eventBus: EventBus
    public val commands: CommandRegistry
    public val permissionService: PermissionService
    public val permissionRegistry: PermissionRegistry
    public val configLoader: ConfigLoader
    public val storage: StorageService
    public val scheduler: Scheduler
    public val services: ServiceRegistry
}
