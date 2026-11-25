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
    version = "1.4.0"
}

// ---------------------------------------------------------------------------
// 开发期产物归集：把所有框架模块 jar 收集到 build/runtime/framework/，把 bootstrap jar
// 复制到 build/runtime/，作为可直接 `java -jar build/runtime/xkbot-bootstrap-*.jar` 运行的产物。
//
// PLAN 第 5.2 节里 mainModule 是 Maven 坐标，本意是由 bootstrap 从 Maven 仓库下载 app/core
// 等模块。但 1.0.0 阶段没有发布，开发期通过这个任务 + bootstrap 的 --framework-dir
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
    ":api:web-api",
    ":core:core-impl",
    ":core:command-brigadier",
    ":core:console-impl",
    ":core:permission-core",
    ":core:permission-xkperm",
    ":core:config-impl",
    ":core:cooldown-impl",
    ":core:plugin-loader",
    ":core:storage-impl",
    ":core:web-console",
    ":core:image-render",
    ":protocol:protocol-common",
    ":protocol:protocol-onebot11",
    ":protocol:protocol-qqbot",
    ":api:qqbot-api",
    ":api:history-api",
    ":core:history-impl",
)

val runtimeRoot = layout.buildDirectory.dir("runtime")
val frameworkOutDir = layout.buildDirectory.dir("runtime/framework")

val collectFrameworkJars by tasks.registering(Copy::class) {
    group = "xkbot"
    description = "把所有框架模块 jar 收集到 build/runtime/framework/"
    // 框架自家 jar 统一加 xkbot- 前缀，避免短名（如 app-1.0.0.jar / api-1.0.0.jar）互相撞名。
    frameworkProjectPaths.forEach { path ->
        from(project(path).tasks.named("jar")) {
            rename { name -> if (name.startsWith("xkbot-")) name else "xkbot-$name" }
        }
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

val collectSamplePlugins by tasks.registering(Copy::class) {
    group = "xkbot"
    description = "把示例插件 jar 复制到 build/runtime/plugins/"
    from(project(":samples:echo-plugin").tasks.named("jar"))
    from(project(":samples:custom-page-plugin").tasks.named("jar"))
    into(layout.buildDirectory.dir("runtime/plugins"))
}

tasks.register("assembleRuntime") {
    group = "xkbot"
    description = "归集 bootstrap + framework 产物，开发期可直接 java -jar 运行"
    dependsOn(collectFrameworkJars, collectBootstrapJar, collectRuntimeScripts, collectSamplePlugins)
    doLast {
        logger.lifecycle("Runtime 已生成: {}", runtimeRoot.get().asFile.absolutePath)
        logger.lifecycle("启动方式（Windows cmd / 中文乱码用户）: cd build/runtime && run-xkbot.cmd")
        logger.lifecycle("启动方式（Linux / macOS / Git Bash）: cd build/runtime && ./run-xkbot.sh")
        logger.lifecycle("或裸 jar 启动: java -jar build/runtime/xkbot-bootstrap-{}.jar", project.version)
    }
}

// ---------------------------------------------------------------------------
// xkbotDistZip：把 build/runtime/ 打成一份「解压即用」的 zip。
//
// zip 内顶层目录 `xkbot-<version>/`，避免裸解压污染用户当前目录；包含 bootstrap jar、
// framework/ 全部 jar、启动脚本、空 plugins/ 占位 + README。不含 data/ / libs/ / logs/
// （前者是用户运行期数据；libs/ 由 bootstrap 首次启动联网下载）。
// ---------------------------------------------------------------------------

val distRoot = "xkbot-${project.version}"

// 在 build/ 下真实生成 plugins/.keep 与 README.md，作为 zip 的稳定输入源。
// 方便 Gradle 算 input hash 走增量构建，不依赖运行期临时文件。
val prepareDistExtras by tasks.registering {
    group = "xkbot"
    description = "为 xkbotDistZip 准备 plugins/.keep 占位与 dist README"
    val outDir = layout.buildDirectory.dir("dist-extras")
    outputs.dir(outDir)
    doLast {
        val pluginsKeep = outDir.get().file("plugins/.keep").asFile
        pluginsKeep.parentFile.mkdirs()
        pluginsKeep.writeText("# 把插件 jar 放进这个目录；XkBot 启动时会自动加载\n")

        val readme = outDir.get().file("README.md").asFile
        readme.writeText(
            """
            # XkBot ${project.version}

            ## 启动

            **Linux / macOS**:
            ```
            ./run-xkbot.sh
            ```

            **Windows cmd**:
            ```
            run-xkbot.cmd
            ```

            **裸 jar**（任意支持 UTF-8 的终端）:
            ```
            java -jar xkbot-bootstrap-${project.version}.jar
            ```

            首次启动会联网下载约 60 个第三方依赖到 `libs/`，需要 30-60 秒。

            ## 目录结构

            - `xkbot-bootstrap-*.jar` — 启动入口
            - `framework/` — 框架自家 jar（xkbot-*）
            - `plugins/` — 把你的插件 jar 放这里
            - 运行期会创建 `data/`（H2 数据库 / 权限数据）、`libs/`（依赖缓存）、`logs/`

            ## 配置

            首次启动后会在当前目录生成 `config.conf`，按需修改：

            - `permission.provider = "xkperm"` 启用内置权限系统；改成 `"noop"` 跑无权限模式
            - `protocol.onebot.forward-ws.enabled = true` + `url` 接你的 OneBot 实现
            - 详见 `config.conf` 内的注释

            ## 排错

            - 启动报错前先看 `logs/xkbot.log`
            - 权限不生效 → 用 `/perm check <节点> <QQ号>` 看判定来源
            - 详细文档见上游仓库 `docs/`
            """.trimIndent()
        )
    }
}

val xkbotDistZip by tasks.registering(Zip::class) {
    group = "xkbot"
    description = "把 build/runtime/ 打成解压即用的 xkbot-<version>.zip"
    dependsOn("assembleRuntime", prepareDistExtras)

    archiveBaseName.set("xkbot")
    archiveVersion.set(project.version.toString())
    destinationDirectory.set(layout.buildDirectory.dir("dist"))

    // 整个 build/runtime/ 进 zip 顶层目录 xkbot-<version>/
    from(runtimeRoot) {
        into(distRoot)
        // 不打包用户运行期产物
        exclude("data/**", "logs/**", "libs/**", "plugins/**")
        // .sh 保持可执行位（Windows zip 工具会丢，但 Linux unzip / Git Bash 会保留）
        filesMatching("*.sh") {
            permissions { unix("rwxr-xr-x") }
        }
    }

    // plugins/.keep 占位 + README.md（来自 prepareDistExtras）
    from(prepareDistExtras.map { it.outputs.files.singleFile }) {
        into(distRoot)
    }

    doLast {
        val zipFile = archiveFile.get().asFile
        logger.lifecycle("dist zip 已生成: {} ({} KB)", zipFile.absolutePath, zipFile.length() / 1024)
        logger.lifecycle("解压方式：unzip {}", zipFile.name)
        logger.lifecycle("启动方式：cd {} && ./run-xkbot.sh   (或 Windows: run-xkbot.cmd)", distRoot)
    }
}
