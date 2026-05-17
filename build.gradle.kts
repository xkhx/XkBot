// 根脚本只做 group/version 与 conventions plugin 的传播。
// 各子项目通过 buildSrc 中的预编译 conventions plugin 注入编译选项。

plugins {
    id("xkbot.kotlin-conventions") apply false
    id("xkbot.api-conventions") apply false
    id("xkbot.java-conventions") apply false
}

allprojects {
    group = "top.zoyn.xkbot"
    version = "0.1.0-SNAPSHOT"
}

// ---------------------------------------------------------------------------
// 开发期产物归集：把所有框架模块 jar 收集到 build/runtime/framework/，把 bootstrap jar
// 复制到 build/runtime/，作为可直接 `java -jar build/runtime/xkbot-bootstrap-*.jar` 运行的产物。
//
// PLAN 第 5.2 节里 mainModule 是 Maven 坐标，本意是由 bootstrap 从 Maven 仓库下载 app/core
// 等模块。但 0.1.0-SNAPSHOT 阶段没有发布，开发期通过这个任务 + bootstrap 的 --framework-dir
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

tasks.register("assembleRuntime") {
    group = "xkbot"
    description = "归集 bootstrap + framework 产物，开发期可直接 java -jar 运行"
    dependsOn(collectFrameworkJars, collectBootstrapJar)
    doLast {
        logger.lifecycle("Runtime 已生成: {}", runtimeRoot.get().asFile.absolutePath)
        logger.lifecycle("启动方式: java -jar build/runtime/xkbot-bootstrap-{}.jar", project.version)
    }
}
