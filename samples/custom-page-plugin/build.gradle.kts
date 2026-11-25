import org.gradle.internal.os.OperatingSystem

plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    // 与 echo-plugin 相同：只 compileOnly plugin-api（透传 web-api、coroutines、serialization、slf4j）
    compileOnly(project(":api:plugin-api"))
}

tasks.jar {
    archiveBaseName.set("custom-page-plugin")
}

// ----------------------------------------------------------------------------
// Tier 2 前端：web-src/（pnpm workspace 成员 @xkbot/sample-custom-page，workspace 根在
// core/web-console/ui/）。产物输出到 src/main/resources/web/（editor-<hash>.js + xkbot-web.json），
// processResources 依赖它，随 jar 打进 web/ 目录。
//
// - `-PskipUi=true` 或 XKBOT_SKIP_UI=1 跳过（使用已提交 / 上次构建的产物）
// - 依赖 :core:web-console:uiInstall 安装 workspace 依赖
// ----------------------------------------------------------------------------

val uiWorkspace = rootProject.layout.projectDirectory.dir("core/web-console/ui")
val webSrcDir = layout.projectDirectory.dir("web-src")
val webOutDir = layout.projectDirectory.dir("src/main/resources/web")
val pnpmCommand = if (OperatingSystem.current().isWindows) "pnpm.cmd" else "pnpm"
val skipUi = providers.gradleProperty("skipUi").map { it.toBoolean() }
    .orElse(providers.environmentVariable("XKBOT_SKIP_UI").map { it == "1" || it.toBoolean() })
    .orElse(false)
val webPresent = webSrcDir.file("package.json").asFile.exists() && uiWorkspace.file("package.json").asFile.exists()

val webBuild = tasks.register<Exec>("webBuild") {
    description = "构建词库编辑器前端，产物输出到 src/main/resources/web/"
    group = "frontend"
    dependsOn(":core:web-console:uiInstall")
    onlyIf { webPresent && !skipUi.get() }
    workingDir = uiWorkspace.asFile
    commandLine(pnpmCommand, "--filter", "@xkbot/sample-custom-page", "build")
    inputs.files(
        fileTree(webSrcDir) { exclude("**/node_modules/**", "**/dist/**", "**/*.tsbuildinfo") },
        fileTree(uiWorkspace.dir("packages/plugin-sdk")) { exclude("**/node_modules/**") },
    )
    outputs.dir(webOutDir)
}

tasks.named("processResources") {
    dependsOn(webBuild)
}
