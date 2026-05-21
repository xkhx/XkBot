package top.zoyn.xkbot.core.service

import top.zoyn.xkbot.api.plugin.ServiceRegistry
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass

/**
 * 简单 [ServiceRegistry] 实现: 按 [KClass] 直接索引。
 */
public class SimpleServiceRegistry : ServiceRegistry {

    private val services: MutableMap<KClass<*>, Any> = ConcurrentHashMap()

    override fun <T : Any> registerService(klass: KClass<T>, service: T): AutoCloseable {
        services[klass] = service
        return AutoCloseable { services.remove(klass, service) }
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> getService(klass: KClass<T>): T? = services[klass] as T?
}
