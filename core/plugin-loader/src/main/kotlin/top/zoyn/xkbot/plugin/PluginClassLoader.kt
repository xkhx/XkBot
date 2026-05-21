package top.zoyn.xkbot.plugin

import java.net.URL
import java.net.URLClassLoader

/**
 * 插件 ClassLoader: parent-last，确保插件先看自己的类，再看共享 API/框架。
 *
 * 类查找顺序: 
 * 1. 自身已加载缓存。
 * 2. 共享 API 类（来自传入的 [apiClassLoader]）。
 * 3. 自身 URLClassPath。
 * 4. 父加载器（框架）。
 */
public class PluginClassLoader(
    name: String,
    urls: Array<URL>,
    parent: ClassLoader,
    private val apiClassLoader: ClassLoader,
) : URLClassLoader(name, urls, parent) {

    init { registerAsParallelCapable() }

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        synchronized(getClassLoadingLock(name)) {
            findLoadedClass(name)?.let { if (resolve) resolveClass(it); return it }

            // 共享 API: 让插件可以访问 top.zoyn.xkbot.api.*
            if (name.startsWith("top.zoyn.xkbot.api.") ||
                name.startsWith("kotlin.") ||
                name.startsWith("kotlinx.coroutines.") ||
                name.startsWith("kotlinx.serialization.") ||
                name.startsWith("org.slf4j.") ||
                name.startsWith("java.") ||
                name.startsWith("javax.")
            ) {
                try {
                    return apiClassLoader.loadClass(name).also { if (resolve) resolveClass(it) }
                } catch (_: ClassNotFoundException) {
                    // 继续尝试 self
                }
            }

            return try {
                findClass(name).also { if (resolve) resolveClass(it) }
            } catch (_: ClassNotFoundException) {
                super.loadClass(name, resolve)
            }
        }
    }

    public companion object {
        init { registerAsParallelCapable() }
    }
}
