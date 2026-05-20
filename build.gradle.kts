// 根脚本只做 group/version 与 conventions plugin 的传播。
// 各子项目通过 buildSrc 中的预编译 conventions plugin 注入编译选项。

import org.apache.tools.ant.filters.FixCrLfFilter

plugins {
    id("xkbot.kotlin-conventions") apply false
    id("xkbot.api-conventions") apply false
    id("xkbot.java-conventions") apply false
}

allprojects {
    group = "top.zoyn.xkbot"
    version = "0.2.1-SNAPSHOT"
}

// ---------------------------------------------------------------------------
// 开发期产物归集：把所有框架模块 jar 收集到 build/runtime/framework/，把 bootstrap jar
// 复制到 build/runtime/，作为可直接 `java -jar build/runtime/xkbot-bootstrap-*.jar` 运行的产物。
//
// PLAN 第 5.2 节里 mainModule 是 Maven 坐标，本意是由 bootstrap 从 Maven 仓库下载 app/core
// 等模块。但 0.2.1-SNAPSHOT 阶段没有发布，开发期通过这个任务 + bootstrap 的 --framework-dir
// 通道跑通启动路径；正式发布后该目录可以为空，框架自身也走 libs.json。
// ---------------------------------------------------------------------------

val frameworkProjectPaths = listOf(
    ":app",
    ":api:core-api",
    ":api:command-api",
    ":api:permission-api",
    ":api:config-api",
    ":api:plugin-api",
    ":api:storage-api",
    ":core:core-impl",
    ":core:command-brigadier",
    ":core:console-impl",
    ":core:permission-core",
    ":core:config-impl",
    ":core:cooldown-impl",
    ":core:plugin-loader",
    ":core:storage-impl",
    ":permission-luckperms",
    ":protocol:protocol-common",
    ":protocol:protocol-onebot11",
)

val runtimeRoot = layout.buildDirectory.dir("runtime")
val frameworkOutDir = layout.buildDirectory.dir("runtime/framework")

// LP 自家依赖：LP common.jar 的 <clinit> 直接引用 Guava 的 ImmutableList，
// Adventure/Gson/Okio/byte-buddy/Caffeine/Configurate × 4 等也都是 compile-scope。
// LP standalone 把这些一并装进 standalone-loader，我们没走 standalone 路径，
// 所以必须自己把它们也复制到 framework/，让 IsolatedClassLoader 能解析 LP 静态初始化。
//
// 注意：这部分会跟 framework 自身的依赖（特别是 Caffeine 3.2.0 vs LP 要的 2.9.0）冲突。
// 解决：framework 自己的 jar 在 collectFrameworkJars 里早进 from()，DuplicatesStrategy.WARN
// 会保留先到的。换句话说 LP 拿到 framework 的 Caffeine 3.2.0；多数情况下 LP 2.9 → 3.2
// API 兼容（CacheBuilder / LoadingCache 接口稳定），自用场景能跑。
// 完整 lp-CL 隔离留待 1.0.0-RC 把 LP common 真正搬到 lp-CL（PLAN §11.4 二阶段）。
val lpFrameworkArtifacts by configurations.creating {
    isCanBeResolved = true
    isCanBeConsumed = false
    isTransitive = true
    // Caffeine 2.9.0 同时发布 external / shadowed 两种 variant，需要明确选 external（普通 jar）。
    attributes {
        attribute(
            org.gradle.api.attributes.Bundling.BUNDLING_ATTRIBUTE,
            objects.named(org.gradle.api.attributes.Bundling::class, org.gradle.api.attributes.Bundling.EXTERNAL),
        )
    }
}

dependencies {
    lpFrameworkArtifacts(libs.luckperms.api)
    lpFrameworkArtifacts(libs.luckperms.common)
}

val collectFrameworkJars by tasks.registering(Copy::class) {
    group = "xkbot"
    description = "把所有框架模块 jar 收集到 build/runtime/framework/"
    // 框架自家 jar 加 xkbot- 前缀（除非已经叫 xkbot-）；与 LP 那一组的 luckperms- 前缀视觉对齐，
    // 也避免短名（如 app-0.2.1-SNAPSHOT.jar / api-0.2.1-SNAPSHOT.jar）跟 LP 自带的同名 jar 撞。
    frameworkProjectPaths.forEach { path ->
        from(project(path).tasks.named("jar")) {
            rename { name -> if (name.startsWith("xkbot-")) name else "xkbot-$name" }
        }
    }
    // LP common / api + 18 个 compile-scope 传递依赖（Adventure / Guava / Gson / OkHttp / Okio
    // / byte-buddy / Caffeine 2.9 / Configurate × 4 / event-api / checker-qual）。
    // 全部加 luckperms- 前缀，方便用户 ls framework/ 一眼分清"框架自家 vs LP 阵营"。
    // 缺失时（用户没跑 setup-luckperms）lenient 不抛错，由 assembleRuntime 打 warning。
    from(lpFrameworkArtifacts.incoming.artifactView { lenient(true) }.files) {
        rename { name -> if (name.startsWith("luckperms-")) name else "luckperms-$name" }
    }
    into(frameworkOutDir)
    duplicatesStrategy = DuplicatesStrategy.WARN
}

val collectBootstrapJar by tasks.registering(Copy::class) {
    group = "xkbot"
    description = "把 bootstrap jar 复制到 build/runtime/"
    from(project(":bootstrap").tasks.named("jar"))
    into(runtimeRoot)
}

val collectRuntimeScripts by tasks.registering(Copy::class) {
    group = "xkbot"
    description = "把启动脚本（run-xkbot.cmd / .sh）复制到 build/runtime/"
    // .cmd 强制 CRLF：cmd.exe 解析 LF 行尾的批处理会把多行命令拼到一起，
    // 触发 'nsole' / 'ework-dir' 之类的诡异错误。
    // .sh  强制 LF：bash / dash 看到 CRLF 会把 \r 当成命令名一部分，同样炸。
    val crlf = FixCrLfFilter.CrLf().apply { value = "crlf" }
    val lf = FixCrLfFilter.CrLf().apply { value = "lf" }
    from(layout.projectDirectory.dir("scripts")) {
        include("run-xkbot.cmd")
        filter(mapOf("eol" to crlf), FixCrLfFilter::class.java)
    }
    from(layout.projectDirectory.dir("scripts")) {
        include("run-xkbot.sh")
        filter(mapOf("eol" to lf), FixCrLfFilter::class.java)
    }
    into(runtimeRoot)
    filePermissions {
        unix("rwxr-xr-x") // 让 .sh 在 Linux/macOS 上可执行
    }
}

tasks.register("assembleRuntime") {
    group = "xkbot"
    description = "归集 bootstrap + framework 产物，开发期可直接 java -jar 运行"
    dependsOn(collectFrameworkJars, collectBootstrapJar, collectRuntimeScripts)
    doLast {
        val frameworkDir = frameworkOutDir.get().asFile
        val files = frameworkDir.listFiles()?.toList().orEmpty()
        val hasLpCommon = files.any { it.name.startsWith("luckperms-common-") && it.name.endsWith(".jar") }
        val hasLpApi = files.any { it.name.startsWith("luckperms-api-") && it.name.endsWith(".jar") }
        logger.lifecycle("Runtime 已生成: {}", runtimeRoot.get().asFile.absolutePath)
        if (hasLpCommon && hasLpApi) {
            logger.lifecycle("LuckPerms 运行时已就位（framework/luckperms-common-*.jar + luckperms-api-*.jar），权限会真启动")
        } else {
            // 兜底分支：lpFrameworkArtifacts 用 lenient artifactView，理论上 ~/.m2 缺 LP 时不抛错。
            // 但通常用户先卡在 :permission-luckperms:compileKotlin（compileOnly LP 解析失败），
            // 所以这条 warning 只是防御性日志，实际触发概率低。
            logger.warn(
                "framework/ 缺少 LuckPerms 运行时（luckperms-common-*.jar / luckperms-api-*.jar）。\n" +
                    "    启动时 LP 将退化到 noop（无法 setPermission）。\n" +
                    "    启用步骤：(1) git submodule update --init " +
                    "(2) scripts/setup-luckperms.cmd（Windows）或 bash scripts/setup-luckperms.sh（Unix） " +
                    "(3) 重跑 gradlew assembleRuntime"
            )
        }
        logger.lifecycle("启动方式（Windows cmd / 中文乱码用户）: cd build/runtime && run-xkbot.cmd")
        logger.lifecycle("启动方式（Linux / macOS / Git Bash）: cd build/runtime && ./run-xkbot.sh")
        logger.lifecycle("或裸 jar 启动: java -jar build/runtime/xkbot-bootstrap-{}.jar", project.version)
    }
}
