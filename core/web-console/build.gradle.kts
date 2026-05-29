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
    implementation(libs.slf4j.api)
    implementation(libs.logback.classic)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    // 账号 store 测试用 H2 in-memory；运行时无依赖（生产由 storage-impl 提供 DataSource）
    testImplementation(libs.h2)
}

// ----------------------------------------------------------------------------
// 前端构建集成：把 `pnpm run build` 接到 Gradle，让 :app:assembleRuntime 链式触发。
//
// 设计要点：
// - 仅当用户已装 pnpm 时启用；缺失时给清晰错误，不假装成功
// - inputs / outputs 让 Gradle 增量构建：前端源码或配置变了才重跑 pnpm
// - Windows 用 pnpm.cmd，Unix 用 pnpm
// - copy-to-resources.mjs 把产物复制到 src/main/resources/web/，processResources 直接用
// ----------------------------------------------------------------------------

val frontendDir = layout.projectDirectory.dir("frontend")
val frontendOutputDir = layout.projectDirectory.dir("src/main/resources/web")

val pnpmCommand = if (OperatingSystem.current().isWindows) "pnpm.cmd" else "pnpm"

val frontendInstall = tasks.register<Exec>("frontendInstall") {
    description = "执行 pnpm install 安装前端依赖"
    group = "frontend"
    workingDir = frontendDir.asFile
    commandLine(pnpmCommand, "install", "--frozen-lockfile")
    inputs.file(frontendDir.file("package.json"))
    inputs.file(frontendDir.file("pnpm-lock.yaml"))
    outputs.dir(frontendDir.dir("node_modules"))
    // 友好错误：pnpm 缺失时给出装机提示而不是冰冷的 IOException
    doFirst {
        val cmdName = pnpmCommand
        val onPath = System.getenv("PATH")
            ?.split(File.pathSeparator)
            ?.any { dir -> File(dir, cmdName).exists() } == true
        if (!onPath) {
            throw GradleException(
                "未找到 $cmdName，前端构建无法进行。" +
                    "请安装 pnpm（npm i -g pnpm）后重试，或手动 cd core/web-console/frontend && pnpm build。",
            )
        }
    }
}

val frontendBuild = tasks.register<Exec>("frontendBuild") {
    description = "编译前端 SPA 并拷贝到 src/main/resources/web/"
    group = "frontend"
    dependsOn(frontendInstall)
    workingDir = frontendDir.asFile
    commandLine(pnpmCommand, "run", "build")
    // 输入：前端源码 + 关键配置；变更触发增量构建
    inputs.dir(frontendDir.dir("app"))
    inputs.dir(frontendDir.dir("public"))
    inputs.dir(frontendDir.dir("scripts"))
    inputs.file(frontendDir.file("package.json"))
    inputs.file(frontendDir.file("pnpm-lock.yaml"))
    inputs.file(frontendDir.file("vite.config.ts"))
    inputs.file(frontendDir.file("react-router.config.ts"))
    inputs.file(frontendDir.file("tsconfig.json"))
    // 输出：最终产物路径，由 copy-to-resources.mjs 写入
    outputs.dir(frontendOutputDir)
}

// 让 processResources 等前端构建完成；这样 jar / assembleRuntime 拿到的资源已是最新
tasks.named("processResources") {
    dependsOn(frontendBuild)
}
