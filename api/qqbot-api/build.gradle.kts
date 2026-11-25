plugins {
    id("xkbot.api-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":api:core-api"))
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
