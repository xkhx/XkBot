package top.zoyn.xkbot.permission.luckperms.lp

import me.lucko.luckperms.common.plugin.classpath.ClassPathAppender
import java.net.URL
import java.nio.file.Path

/**
 * LuckPerms [ClassPathAppender] 的 XkBot 实现。
 *
 * 阶段 6b-2-B: 
 * - 通过 [urlSink] lambda 委托到 lp-CL 的 `addUrl`；framework-CL 的
 *   `LuckPermsRuntime.attach` 闭包构造该 lambda 并跨 CL 注入。
 * - LP `plugin.enable()` 内部 `loadStorageDependencies` 会对 H2 / SQLite 等 `shouldAutoLoad=false`
 *   的 dep 走自己的 `obtainClassLoaderWith`（独立 IsolatedClassLoader），不会调到本 appender。
 *   本 appender 主要服务于 `loadStorageDependencies` 中的 messaging 等 `shouldAutoLoad=true` jar。
 *
 * **类加载约束**: 本类必须由 lp-CL 加载（`ClassPathAppender` 接口在 lp-CL）。
 * `kotlin.jvm.functions.Function1` 与 `java.net.URL` 都在 lp-CL 白名单内，跨 CL 共享，
 * 因此 [urlSink] 可由 framework-CL 闭包构造后传入。
 */
internal class BotClassPathAppender(
    private val urlSink: (URL) -> Unit,
) : ClassPathAppender {

    override fun addJarToClasspath(file: Path) {
        urlSink(file.toUri().toURL())
    }

    override fun close() {
        // lp-CL 由 LuckPermsRuntime.close() 统一关闭；此处不主动关 lpCL，避免 LP plugin.disable
        // 在 close lp-CL 之后还有别的代码引用导致死锁/异常。
    }
}
