plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    api(project(":api:storage-api"))
    implementation(project(":api:core-api"))
    implementation(project(":api:qqbot-api"))
    implementation(project(":core:config-impl"))

    api(libs.hikari)
    api(libs.h2)
    implementation(libs.exposed.core)
    implementation(libs.exposed.jdbc)
    implementation(libs.flyway.core)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
