plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":api:history-api"))
    implementation(project(":api:core-api"))
    implementation(project(":api:storage-api"))
    implementation(project(":core:core-impl"))

    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.flyway.core)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.h2)
    testImplementation(libs.hikari)
    testRuntimeOnly(libs.junit.platform.launcher)
}
