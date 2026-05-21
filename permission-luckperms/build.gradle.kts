plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    api(project(":api:permission-api"))
    // LpCommandHandler 用 CommandRegistry / CommandSource 注册 /lp 命令到 framework dispatcher
    implementation(project(":api:command-api"))
    implementation(project(":api:core-api"))
    implementation(libs.slf4j.api)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.brigadier)

    // LuckPerms 编译期接口（来源于 ~/.m2，由 scripts/setup-luckperms.cmd 发布）。
    // 阶段 1 仅用接口签名实现 BotLuckPermsBootstrap 骨架；运行时 jar 在阶段 6b
    // 由 bootstrap 在 enabledWhen=permission.provider==luckperms 时下载。
    compileOnly(libs.luckperms.api)
    compileOnly(libs.luckperms.common)
    compileOnly(libs.luckperms.common.loader.utils)
    // Jansi：ColorTranslator 在 lp-CL 里用 Jansi API 构造 ANSI 序列；
    // 运行期由 framework-CL（libs/）提供，编译期 compileOnly 即可。
    compileOnly(libs.jansi)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    // 测试需要真实 LP 类才能 new BotLuckPermsBootstrap
    testImplementation(libs.luckperms.api)
    testImplementation(libs.luckperms.common)
    testImplementation(libs.luckperms.common.loader.utils)
    // LP /lp 命令测试用 BrigadierCommandRegistry 真实 dispatcher
    testImplementation(project(":core:command-brigadier"))
    // LP EventBridge 测试用 SharedFlowEventBus 验证事件转发
    testImplementation(project(":core:core-impl"))
}

// LP DependencyManager 在 build/lp-test-libs/ 下载真实 jar 缓存；并行 worker 写
// 同一目录会冲突。强制单 fork 串行，让 LP 自带 SHA-256 缓存正常生效。
tasks.test {
    maxParallelForks = 1
}
