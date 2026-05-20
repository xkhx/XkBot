plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":api:config-api"))
    implementation(project(":api:core-api"))
    implementation(project(":api:command-api"))

    implementation(libs.hoplite.core)
    implementation(libs.hoplite.hocon)
    implementation(libs.typesafe.config)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    // Hoplite 通过 kotlin-reflect 解析 data class（KClass.isData / memberProperties / primaryConstructor）；
    // HoconConfigSerializer / ConfigInjector 也直接用反射，所以从 runtimeOnly 提为 implementation。
    implementation(libs.kotlin.reflect)
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
