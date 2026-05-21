package top.zoyn.xkbot.permission.luckperms.lp.lpstub

import me.lucko.luckperms.common.cacheddata.CacheMetadata
import me.lucko.luckperms.common.calculator.CalculatorFactory
import me.lucko.luckperms.common.calculator.PermissionCalculator
import me.lucko.luckperms.common.calculator.processor.DirectProcessor
import me.lucko.luckperms.common.calculator.processor.PermissionProcessor
import me.lucko.luckperms.common.calculator.processor.RegexProcessor
import me.lucko.luckperms.common.calculator.processor.SpongeWildcardProcessor
import me.lucko.luckperms.common.calculator.processor.WildcardProcessor
import me.lucko.luckperms.common.config.ConfigKeys
import net.luckperms.api.query.QueryOptions
import top.zoyn.xkbot.permission.luckperms.lp.BotLuckPermsPlugin

/**
 * 对应 LP standalone `StandaloneCalculatorFactory`。按 plugin 配置选择性追加 regex / wildcard
 * processor，最终交给 LP `PermissionCalculator` 做求值。
 *
 * **类加载约束**: lp-CL。
 */
internal class BotCalculatorFactory(private val plugin: BotLuckPermsPlugin) : CalculatorFactory {

    override fun build(queryOptions: QueryOptions, metadata: CacheMetadata): PermissionCalculator {
        val processors: MutableList<PermissionProcessor> = ArrayList(8)
        processors.add(DirectProcessor())

        val cfg = plugin.configuration
        if (cfg.get(ConfigKeys.APPLYING_REGEX)) processors.add(RegexProcessor())
        if (cfg.get(ConfigKeys.APPLYING_WILDCARDS)) processors.add(WildcardProcessor())
        if (cfg.get(ConfigKeys.APPLYING_WILDCARDS_SPONGE)) processors.add(SpongeWildcardProcessor())

        return PermissionCalculator(plugin, metadata, processors)
    }
}
