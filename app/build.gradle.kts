plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    implementation(project(":api:core-api"))
    implementation(project(":api:command-api"))
    implementation(project(":api:permission-api"))
    implementation(project(":api:config-api"))
    implementation(project(":api:plugin-api"))
    implementation(project(":api:storage-api"))
    implementation(project(":core:core-impl"))
    implementation(project(":core:command-brigadier"))
    implementation(project(":core:console-impl"))
    implementation(project(":core:permission-core"))
    implementation(project(":core:config-impl"))
    implementation(project(":core:cooldown-impl"))
    implementation(project(":core:plugin-loader"))
    implementation(project(":core:storage-impl"))
    implementation(project(":core:web-console"))
    implementation(project(":permission-luckperms"))
    implementation(project(":protocol:protocol-common"))
    implementation(project(":protocol:protocol-onebot11"))

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.slf4j)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.hoplite.core)
    implementation(libs.hoplite.hocon)
    implementation(libs.typesafe.config)
    implementation(libs.brigadier)
    implementation(libs.slf4j.api)
    implementation(libs.clikt)
    runtimeOnly(libs.logback.classic)
    runtimeOnly(libs.jansi)
    // 自定义 LevelColorConverter 编译期需要 logback API，仅编译期依赖（运行期由 runtimeOnly 提供）
    compileOnly(libs.logback.classic)
    compileOnly(libs.logback.core)

    testImplementation(libs.junit.jupiter)
    testImplementation(libs.logback.classic)
    testRuntimeOnly(libs.junit.platform.launcher)
}
