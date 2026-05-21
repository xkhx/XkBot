plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    api(project(":api:command-api"))
    api(project(":api:core-api"))
    implementation(project(":api:permission-api"))

    api(libs.brigadier)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testImplementation(project(":core:core-impl"))
    testRuntimeOnly(libs.junit.platform.launcher)
}
