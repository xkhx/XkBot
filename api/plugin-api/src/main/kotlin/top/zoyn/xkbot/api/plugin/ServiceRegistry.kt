package top.zoyn.xkbot.api.plugin

import kotlin.reflect.KClass

/**
 * 插件间互相暴露与发现服务的中心。
 *
 * 例: 插件 A 注册 `MyService` 实现，插件 B 通过 [getService] 获取并调用。
 */
public interface ServiceRegistry {

    public fun <T : Any> registerService(klass: KClass<T>, service: T): AutoCloseable

    public fun <T : Any> getService(klass: KClass<T>): T?
}

public inline fun <reified T : Any> ServiceRegistry.registerService(service: T): AutoCloseable =
    registerService(T::class, service)

public inline fun <reified T : Any> ServiceRegistry.getService(): T? = getService(T::class)
