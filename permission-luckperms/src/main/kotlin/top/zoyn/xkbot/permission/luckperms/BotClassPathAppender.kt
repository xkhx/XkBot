package top.zoyn.xkbot.permission.luckperms

import me.lucko.luckperms.common.plugin.classpath.ClassPathAppender
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Path

/**
 * LuckPerms [ClassPathAppender] 的 XkBot 实现。
 *
 * 阶段 1（M6a）：
 * - 用一个独立的 [URLClassLoader] 子类收集 LP 通过 `addJarToClasspath` 投递的 jar；
 * - 子类把 [URLClassLoader.addURL]（protected）暴露成 public，避开 JDK 9+ 模块
 *   系统对 java.base 反射的 `InaccessibleObjectException`；
 * - parent 由构造时传入（一般是当前模块 CL）。
 *
 * 阶段 6b（待办）：
 * - 把 [parent] 替换为 bootstrap 提供的 IsolatedClassLoader（parent-last 隔离）；
 * - 与 LP 自带 `JarInJarClassPathAppender` 对齐（LP 上游也用类似 subclass 思路）。
 */
internal class BotClassPathAppender(
    parent: ClassLoader,
) : ClassPathAppender {

    /** 当前用于追加 jar 的 ClassLoader；阶段 1 无消费者，仅用于占位。 */
    val classLoader: ExposingURLClassLoader = ExposingURLClassLoader(parent)

    override fun addJarToClasspath(file: Path) {
        classLoader.addUrl(file.toUri().toURL())
    }

    override fun close() {
        classLoader.close()
    }

    /**
     * [URLClassLoader] 的 thin 子类：把 protected [URLClassLoader.addURL] 重新
     * 暴露为 public，避免在 JDK 9+ 模块系统下用反射触发
     * [java.lang.reflect.InaccessibleObjectException]。
     */
    internal class ExposingURLClassLoader(parent: ClassLoader) :
        URLClassLoader(emptyArray<URL>(), parent) {
        public fun addUrl(url: URL) {
            super.addURL(url)
        }
    }
}
