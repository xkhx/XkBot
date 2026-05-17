plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    api(project(":api:permission-api"))
    implementation(project(":api:core-api"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
