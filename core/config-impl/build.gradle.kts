plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":api:config-api"))
    implementation(project(":api:core-api"))

    implementation(libs.hoplite.core)
    implementation(libs.hoplite.hocon)
    implementation(libs.typesafe.config)
    implementation(libs.kotlinx.serialization.json)
    // Hoplite 2.x 通过 kotlin-reflect 解析 data class（KClass.isData 等）
    runtimeOnly(libs.kotlin.reflect)
    implementation(libs.slf4j.api)
}
