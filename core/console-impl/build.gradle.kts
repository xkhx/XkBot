plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    api(project(":api:command-api"))
    api(project(":api:core-api"))
    implementation(project(":api:permission-api"))
    implementation(project(":api:plugin-api"))
    implementation(project(":core:command-brigadier"))

    implementation(libs.brigadier)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.slf4j.api)
    implementation(libs.jline.terminal)
    implementation(libs.jline.terminal.jansi)
    implementation(libs.jline.reader)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
