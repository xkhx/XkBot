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
    // CBOR 用 cbor 模块；当前 libs 未声明，单独写出来以便 Renovate 跟踪
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-cbor:${libs.versions.serialization.get()}")
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(project(":core:storage-impl"))
    testImplementation(project(":core:config-impl"))
}
