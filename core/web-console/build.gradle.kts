import org.gradle.internal.os.OperatingSystem

plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    implementation(project(":api:core-api"))
    implementation(project(":api:plugin-api"))

    api(libs.ktor.server.core)
    api(libs.ktor.server.cio)
    implementation(libs.ktor.server.websockets)
    implementation(libs.ktor.server.content.negotiation)
    implementation(libs.ktor.server.status.pages)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    // Tier 0 配置表单：反射 @Config 数据类主构造参数
    implementation(libs.kotlin.reflect)
    implementation(libs.slf4j.api)
    implementation(libs.logback.classic)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    // 账号 store 测试用 H2 in-memory；运行时无依赖（生产由 storage-impl 提供 DataSource）
    testImplementation(libs.h2)
    // 路由测试（Cookie / Origin / 响应头 / WebSocket）
    testImplementation(libs.ktor.server.test.host)
    testImplementation(libs.ktor.client.websockets)
}

// ----------------------------------------------------------------------------
// 前端构建集成：core/web-console/ui/（pnpm workspace，见 docs/web-ui-v2/DESIGN.md）。
//
// - `pnpm --filter @xkbot/console build` 把 SPA 产物直接输出到 src/main/resources/web/，
//   processResources 依赖它，因此 jar / :app:assembleRuntime 拿到的总是最新前端
// - 跳过前端构建：`-PskipUi=true` 或环境变量 XKBOT_SKIP_UI=1（只改后端、没装 pnpm 时用）；
//   ui/package.json 不存在时也自动跳过
// - Windows 用 pnpm.cmd，Unix 用 pnpm
// ----------------------------------------------------------------------------

val uiDir = layout.projectDirectory.dir("ui")
val uiOutputDir = layout.projectDirectory.dir("src/main/resources/web")
val pnpmCommand = if (OperatingSystem.current().isWindows) "pnpm.cmd" else "pnpm"
val skipUi = providers.gradleProperty("skipUi").map { it.toBoolean() }
    .orElse(providers.environmentVariable("XKBOT_SKIP_UI").map { it == "1" || it.toBoolean() })
    .orElse(false)
val uiPresent = uiDir.file("package.json").asFile.exists()
val uiSources = fileTree(uiDir) {
    exclude("**/node_modules/**", "**/dist/**", "**/.turbo/**", "**/*.tsbuildinfo")
}

val uiInstall = tasks.register<Exec>("uiInstall") {
    description = "pnpm install 安装 ui/ workspace 依赖"
    group = "frontend"
    onlyIf { uiPresent && !skipUi.get() }
    workingDir = uiDir.asFile
    val frozen = uiDir.file("pnpm-lock.yaml").asFile.exists()
    commandLine(listOf(pnpmCommand, "install") + if (frozen) listOf("--frozen-lockfile") else emptyList())
    inputs.files(fileTree(uiDir) { include("package.json", "pnpm-lock.yaml", "pnpm-workspace.yaml", "*/*/package.json") })
    outputs.dir(uiDir.dir("node_modules"))
    doFirst {
        val onPath = System.getenv("PATH")
            ?.split(File.pathSeparator)
            ?.any { dir -> File(dir, pnpmCommand).exists() } == true
        if (!onPath) {
            throw GradleException(
                "未找到 $pnpmCommand，前端构建无法进行。请安装 pnpm（npm i -g pnpm 或 corepack enable）后重试，" +
                    "或加 -PskipUi=true 跳过前端构建。",
            )
        }
    }
}

val uiBuild = tasks.register<Exec>("uiBuild") {
    description = "构建控制台 SPA，产物输出到 src/main/resources/web/"
    group = "frontend"
    dependsOn(uiInstall)
    onlyIf { uiPresent && !skipUi.get() }
    workingDir = uiDir.asFile
    commandLine(pnpmCommand, "run", "build")
    inputs.files(uiSources)
    outputs.dir(uiOutputDir)
}

tasks.named("processResources") {
    dependsOn(uiBuild)
}
