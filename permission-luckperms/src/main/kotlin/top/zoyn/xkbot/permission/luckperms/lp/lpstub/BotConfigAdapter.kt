package top.zoyn.xkbot.permission.luckperms.lp.lpstub

import me.lucko.luckperms.common.config.generic.adapter.ConfigurateConfigAdapter
import me.lucko.luckperms.common.plugin.LuckPermsPlugin
import ninja.leaping.configurate.ConfigurationNode
import ninja.leaping.configurate.hocon.HoconConfigurationLoader
import ninja.leaping.configurate.loader.ConfigurationLoader
import java.nio.file.Path

/**
 * 使用 HOCON（`.conf`）作为 LP 配置格式，与 LuckPerms-Mirai / Sponge 一致。
 *
 * 优势: 
 * - 用户只需维护一种配置格式（框架主配置 `config.conf` 也是 HOCON）。
 * - HOCON 支持注释、include、substitution，比 YAML 更适合复杂配置。
 * - LP common 自带 `configurate-hocon-3.7.2.jar`（已在 framework/ 里），无需额外依赖。
 *
 * **类加载约束**: lp-CL；configurate-hocon 由 LP DependencyManager 在 plugin.load
 * 阶段（`getGlobalDependencies` 包含 CONFIGURATE_*）拉到 lp-CL。
 */
internal class BotConfigAdapter(plugin: LuckPermsPlugin, path: Path) : ConfigurateConfigAdapter(plugin, path) {
    override fun createLoader(path: Path): ConfigurationLoader<out ConfigurationNode> =
        HoconConfigurationLoader.builder().setPath(path).build()
}
