package top.zoyn.xkbot.permission.luckperms.lp.lpstub

import me.lucko.luckperms.common.config.generic.adapter.ConfigurateConfigAdapter
import me.lucko.luckperms.common.plugin.LuckPermsPlugin
import ninja.leaping.configurate.ConfigurationNode
import ninja.leaping.configurate.loader.ConfigurationLoader
import ninja.leaping.configurate.yaml.YAMLConfigurationLoader
import java.nio.file.Path

/**
 * 与 LP standalone 一致：用 SnakeYAML 走 configurate-yaml 读 `config.yml`。
 *
 * **类加载约束**：lp-CL；configurate / SnakeYAML 由 LP DependencyManager 在 plugin.load
 * 阶段（`getGlobalDependencies` 包含 CONFIGURATE_*）拉到 lp-CL。
 */
internal class BotConfigAdapter(plugin: LuckPermsPlugin, path: Path) : ConfigurateConfigAdapter(plugin, path) {
    override fun createLoader(path: Path): ConfigurationLoader<out ConfigurationNode> =
        YAMLConfigurationLoader.builder().setPath(path).build()
}
