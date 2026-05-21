package top.zoyn.xkbot.permission

import org.slf4j.LoggerFactory
import top.zoyn.xkbot.api.permission.PermissionManager
import top.zoyn.xkbot.api.permission.PermissionProvider
import top.zoyn.xkbot.api.permission.PermissionRegistry
import top.zoyn.xkbot.api.permission.PermissionService
import top.zoyn.xkbot.api.permission.ProviderEnv
import java.util.ServiceLoader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * 默认 [PermissionManager] 实现。
 *
 * 启动顺序: 
 * 1. 框架构造时主动注册 [NoopPermissionProvider]。
 * 2. 通过 [discoverFromServiceLoader] 自动发现 jar 中暴露的 Provider。
 * 3. 配置中 `permission.provider` 决定 [activate] 哪一个。
 */
public class DefaultPermissionManager(
    private val registry: PermissionRegistry,
) : PermissionManager {

    private val logger = LoggerFactory.getLogger(DefaultPermissionManager::class.java)
    private val providers: MutableMap<String, PermissionProvider> = ConcurrentHashMap()
    private val activeRef: AtomicReference<PermissionProvider> = AtomicReference(NoopPermissionProvider().also {
        providers[it.id] = it
    })

    override val service: PermissionService = DefaultingPermissionService({ activeRef.get() }, registry)

    override fun register(provider: PermissionProvider) {
        if (providers.putIfAbsent(provider.id, provider) != null) {
            logger.warn("Provider id={} 已存在，忽略重复注册", provider.id)
        }
    }

    override fun unregister(id: String) {
        if (id == "noop") return
        providers.remove(id)
    }

    override fun list(): List<PermissionProvider> = providers.values.sortedBy { it.id }

    override fun active(): PermissionProvider? = activeRef.get()

    override suspend fun activate(id: String, env: ProviderEnv): PermissionProvider {
        val target = providers[id] ?: error("没有注册的权限 provider: $id；可用: ${providers.keys}")
        val current = activeRef.get()
        if (current === target) return target
        logger.info("切换权限 provider: {} -> {}", current.id, target.id)
        try {
            current.stop()
        } catch (t: Throwable) {
            logger.warn("停止旧 provider {} 时抛错", current.id, t)
        }
        target.start(env)
        activeRef.set(target)
        return target
    }

    /** 通过 Java SPI 发现额外 Provider。框架在启动时调用。 */
    public fun discoverFromServiceLoader(loader: ClassLoader = Thread.currentThread().contextClassLoader) {
        for (provider in ServiceLoader.load(PermissionProvider::class.java, loader)) {
            register(provider)
            logger.debug("通过 ServiceLoader 发现 provider id={} class={}", provider.id, provider.javaClass.name)
        }
    }
}
