plugins {
    id("xkbot.api-conventions")
}

dependencies {
    api(project(":api:core-api"))
    api(project(":api:permission-api"))
    api(libs.brigadier)
    // DSL（commands {} / suggests {} / executes {}）内部用 runBlocking 把 suspend 桥接到
    // brigadier 的非 suspend 回调，所以 coroutines-core 必须暴露给插件 classpath。
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
