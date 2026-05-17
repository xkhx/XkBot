plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    compileOnly(project(":api:core-api"))
    compileOnly(project(":api:command-api"))
    compileOnly(project(":api:permission-api"))
    compileOnly(project(":api:plugin-api"))
    compileOnly(project(":api:config-api"))
    compileOnly(project(":api:storage-api"))

    // DSL 在 command-brigadier 模块；插件需要在编译期看到，但运行时由框架提供。
    compileOnly(project(":core:command-brigadier"))
    compileOnly(libs.brigadier)

    compileOnly(libs.kotlinx.coroutines.core)
    compileOnly(libs.kotlinx.serialization.core)
    compileOnly(libs.slf4j.api)
}

tasks.jar {
    archiveBaseName.set("echo-plugin")
}
