plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    implementation(project(":api:core-api"))
    implementation(libs.caffeine)
    implementation(libs.kotlinx.coroutines.core)
}
