plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":api:core-api"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.slf4j.api)
}
