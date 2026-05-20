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

val collectFrameworkJars by tasks.registering(Copy::class) {
    group = "xkbot"
    description = "把所有框架模块 jar 收集到 build/runtime/framework/"
    frameworkProjectPaths.forEach { path ->
        from(project(path).tasks.named("jar"))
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
        logger.lifecycle("Runtime 已生成: {}", runtimeRoot.get().asFile.absolutePath)
        logger.lifecycle("启动方式（Windows cmd / 中文乱码用户）: cd build/runtime && run-xkbot.cmd")
        logger.lifecycle("启动方式（Linux / macOS / Git Bash）: cd build/runtime && ./run-xkbot.sh")
        logger.lifecycle("或裸 jar 启动: java -jar build/runtime/xkbot-bootstrap-{}.jar", project.version)
    }
}
