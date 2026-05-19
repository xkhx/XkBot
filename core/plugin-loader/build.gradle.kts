plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":api:plugin-api"))
    implementation(project(":api:core-api"))
    implementation(project(":api:command-api"))
    implementation(project(":api:permission-api"))
    implementation(project(":api:config-api"))
    implementation(project(":api:storage-api"))
    implementation(project(":core:core-impl"))
    implementation(project(":core:command-brigadier"))
    implementation(project(":core:permission-core"))
    implementation(project(":core:config-impl"))
    implementation(project(":core:storage-impl"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlin.reflect)
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
