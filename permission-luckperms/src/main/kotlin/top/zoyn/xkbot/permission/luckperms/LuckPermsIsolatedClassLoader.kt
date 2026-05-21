package top.zoyn.xkbot.permission.luckperms

import java.net.URL
import java.net.URLClassLoader

/**
 * LuckPerms 隔离类加载器: parent-last + 白名单。
 *
 * 设计意图: 
 * - 让 LP common 的字节码以及未来 M6b-2 注入的 LP 传递依赖（OkHttp / Adventure / event-api / Caffeine ...）
 *   只在该 ClassLoader 下可见，不污染 framework-CL。
 * - 但 LP 在运行时与 framework 共享: SLF4J 接口、JDK API、Kotlin 运行时、
 *   `top.zoyn.xkbot.api.*` 这些跨边界类型。这部分通过白名单优先委托父加载器。
 *
 * 类查找顺序: 
 * 1. 已加载缓存
 * 2. 命中白名单 → 父加载器
 * 3. child URL 上的 jar（child-first）
 * 4. 兜底再问父加载器（不在白名单也不在 child URL 时）
 *
 * 阶段 6b-1: URL 集合仅 LP `common.jar` 一个 jar；transitive 依赖留 M6b-2 接入。
 */
internal class LuckPermsIsolatedClassLoader(
    urls: Array<URL>,
    parent: ClassLoader,
) : URLClassLoader(urls, parent) {

    init {
        registerAsParallelCapable()
    }

    /**
     * 暴露 protected [URLClassLoader.addURL] 为 public: lp-CL 中的 [top.zoyn.xkbot.permission.luckperms.lp.BotClassPathAppender]
     * 通过闭包调用本方法，把 LP `DependencyManager` 在 plugin.enable 阶段下载的 messaging
     * 等 dep jar 追加到 lp-CL 视野内。
     *
     * 调用安全性: [URLClassLoader.addURL] 内部走 `synchronized(this)` 与 [URLClassPath]，
     * `URLClassLoader` 自身已 [registerAsParallelCapable]，多线程并发安全。
     */
    fun addUrl(url: URL) {
        super.addURL(url)
    }

    /**
     * 父加载器优先放行的包前缀。
     *
     * - `java.` / `javax.` / `sun.` / `jdk.` / `com.sun.` / `org.w3c.` / `org.xml.`: 
     *   JDK 核心，永远只能由 bootstrap CL 提供，强制走 parent。
     * - `org.slf4j.`: LP 的 PluginLogger 通过 SLF4J 委托；接口必须共享，否则 LP 看到的
     *   `Logger` 与 framework 看到的不是同一个 Class，桥接失败。
     * - `top.zoyn.xkbot.api.`: lp-CL 中的代码（M6b-2 起的 BotLuckPermsPlugin 等）需要
     *   `implement PermissionProvider` / 引用 `PermissionSubject` 等 framework API；这部分必须
     *   是同一个 Class，否则反射调用会跨 CL 抛 `ClassCastException`。
     * - `kotlin.` / `kotlinx.coroutines.` / `kotlinx.serialization.` / `org.jetbrains.annotations.`: 
     *   Kotlin 字节码自带 `@NotNull` / metadata 引用，必须从 framework 共享。
     */
    private val parentVisible: List<String> = listOf(
        "java.",
        "javax.",
        "sun.",
        "jdk.",
        "com.sun.",
        "org.w3c.",
        "org.xml.",
        "org.slf4j.",
        "top.zoyn.xkbot.api.",
        "kotlin.",
        "kotlinx.coroutines.",
        "kotlinx.serialization.",
        "org.jetbrains.annotations.",
    )

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        synchronized(getClassLoadingLock(name)) {
            findLoadedClass(name)?.let {
                if (resolve) resolveClass(it)
                return it
            }
            if (parentVisible.any { prefix -> name.startsWith(prefix) }) {
                val loaded = parent.loadClass(name)
                if (resolve) resolveClass(loaded)
                return loaded
            }
            return try {
                val found = findClass(name)
                if (resolve) resolveClass(found)
                found
            } catch (_: ClassNotFoundException) {
                val fallback = parent.loadClass(name)
                if (resolve) resolveClass(fallback)
                fallback
            }
        }
    }
}
