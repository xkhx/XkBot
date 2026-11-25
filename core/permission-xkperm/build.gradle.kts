plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    api(project(":api:permission-api"))
    api(project(":api:core-api"))
    api(libs.hikari)
    api(libs.h2)
    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testImplementation(project(":core:permission-core"))
    testRuntimeOnly(libs.junit.platform.launcher)
}
