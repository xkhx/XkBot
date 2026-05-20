plugins {
    id("xkbot.api-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":api:core-api"))
    api(project(":api:command-api"))
    api(project(":api:permission-api"))
    api(project(":api:config-api"))
    api(project(":api:storage-api"))

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
