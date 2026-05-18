plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    api(project(":api:permission-api"))
    implementation(libs.slf4j.api)
    implementation(libs.kotlinx.coroutines.core)

    // LuckPerms 编译期接口（来源于 ~/.m2，由 scripts/setup-luckperms.cmd 发布）。
    // 阶段 1 仅用接口签名实现 BotLuckPermsBootstrap 骨架；运行时 jar 在阶段 6b
    // 由 bootstrap 在 enabledWhen=permission.provider==luckperms 时下载。
    compileOnly(libs.luckperms.api)
    compileOnly(libs.luckperms.common)
    compileOnly(libs.luckperms.common.loader.utils)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    // 测试需要真实 LP 类才能 new BotLuckPermsBootstrap
    testImplementation(libs.luckperms.api)
    testImplementation(libs.luckperms.common)
    testImplementation(libs.luckperms.common.loader.utils)
}
