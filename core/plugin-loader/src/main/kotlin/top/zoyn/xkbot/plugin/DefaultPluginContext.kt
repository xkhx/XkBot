package top.zoyn.xkbot.plugin

import org.slf4j.Logger
import top.zoyn.xkbot.api.bot.BotClient
import top.zoyn.xkbot.api.command.CommandRegistry
import top.zoyn.xkbot.api.config.ConfigLoader
import top.zoyn.xkbot.api.config.ConfigSerializer
import top.zoyn.xkbot.api.config.ConfigStore
import top.zoyn.xkbot.api.event.EventBus
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.plugin.PluginContext
import top.zoyn.xkbot.api.plugin.PluginDescription
import top.zoyn.xkbot.api.plugin.PluginResourceScope
import top.zoyn.xkbot.api.plugin.ServiceRegistry
import top.zoyn.xkbot.api.scheduler.Scheduler
import top.zoyn.xkbot.api.storage.StorageService
import java.nio.file.Path

/** 默认 [PluginContext] 数据类。 */
public data class DefaultPluginContext(
    override val description: PluginDescription,
    override val dataDirectory: Path,
    override val logger: Logger,
    override val bot: BotClient,
    override val eventBus: EventBus,
    override val commands: CommandRegistry,
    override val permissionService: PermissionService,
    override val permissionRegistry: PermissionRegistry,
    override val configLoader: ConfigLoader,
    override val configSerializer: ConfigSerializer,
    override val configStore: ConfigStore,
    override val storage: StorageService,
    override val scheduler: Scheduler,
    override val services: ServiceRegistry,
    override val resourceScope: PluginResourceScope,
) : PluginContext
