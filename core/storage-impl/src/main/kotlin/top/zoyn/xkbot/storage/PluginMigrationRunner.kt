package top.zoyn.xkbot.storage

import org.flywaydb.core.Flyway
import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.storage.StorageService

/**
 * 跑插件 jar 内 `db/migration/<plugin-id>/` 下的 Flyway migration。
 *
 * 由 `JarPluginManager.loadOne` 在 instance 创建 / `onLoad` 之前调用一次，
 * 保证插件 onLoad 看到的 schema 已 ready。
 *
 * 行为: 
 * - 在 [classLoader]（PluginClassLoader）下查 `db/migration/<pluginId>/` 资源
 * - 不存在则记 debug 日志并跳过
 * - 存在则 Flyway `migrate()` 到 [StorageService.pluginDataSource] 提供的数据源
 *
 * 失败语义: 抛 `RuntimeException` 让 `JarPluginManager` 把当前插件标记为加载失败，
 * 不影响其它插件。
 */
public class PluginMigrationRunner(
    private val storage: StorageService,
) {
    private val logger = LoggerFactory.getLogger(PluginMigrationRunner::class.java)

    public fun migratePlugin(pluginId: String, classLoader: ClassLoader) {
        val resourcePath = "db/migration/$pluginId/"
        val resource = classLoader.getResource(resourcePath)
        if (resource == null) {
            logger.debug("插件 {} 无 db/migration/{}/ 资源，跳过 migration", pluginId, pluginId)
            return
        }
        logger.info("跑插件 migration plugin={} location=classpath:db/migration/{}", pluginId, pluginId)
        Flyway.configure(classLoader)
            .dataSource(storage.pluginDataSource(pluginId))
            .locations("classpath:db/migration/$pluginId")
            .baselineOnMigrate(true)
            .schemas(pluginId)
            .load()
            .migrate()
    }
}
