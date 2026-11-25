plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":protocol:protocol-common"))
    api(project(":api:core-api"))
    api(project(":api:qqbot-api"))
    implementation(project(":core:core-impl"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    // 统一使用 OkHttp 引擎。LuckPerms 的 OkHttp 3.14.9 已隔离在 lp-CL（framework/ 里不再有它），
    // 因此这里不会与 5.x 发生包名撕裂。
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.ktor.client.websockets)
    implementation(libs.ktor.server.cio)
    implementation(libs.ktor.server.core)
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.logback.classic)
    testRuntimeOnly(libs.junit.platform.launcher)
}
