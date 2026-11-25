plugins {
    id("xkbot.api-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    // 权限事件实现 core-api 的 Event 接口；同时保持 permission-api
    // 自身的核心契约（Subject / Provider / Service）独立于 Event 之外，业务用法不变
    api(project(":api:core-api"))
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.core)
    api(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
