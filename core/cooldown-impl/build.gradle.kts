plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    implementation(project(":api:core-api"))
    implementation(project(":api:command-api"))
    implementation(project(":api:storage-api"))

    implementation(libs.caffeine)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.core)
    // CBOR：FixedWindowSnapshot 持久化用 CBOR 编码
    implementation(libs.kotlinx.serialization.cbor)
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(project(":core:storage-impl"))
    testImplementation(project(":core:config-impl"))
}
