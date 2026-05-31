plugins {
    id("xkbot.kotlin-conventions")
    kotlin("plugin.serialization")
    `maven-publish`
}

dependencies {
    // 拿 Message / MessageSegment.Image，把渲染结果包成可直接发送的消息段
    implementation(project(":api:core-api"))
    // MenuRenderer 接口 + MenuEntry：命令菜单图片渲染契约
    implementation(project(":api:command-api"))

    // Tavolo Compose 风格渲染 DSL（Apache-2.0）
    api(libs.tavolo.graphics)
    // Skiko native runtime：开发/运行平台各引一份。runtimeOnly 避免编译期误用平台专有 API
    runtimeOnly(libs.skiko.awt.runtime.windows.x64)
    runtimeOnly(libs.skiko.awt.runtime.linux.x64)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.slf4j.api)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

// Skiko 走 AWT toolkit，服务器无显示环境必须 headless，否则初始化报 HeadlessException
tasks.withType<Test>().configureEach {
    systemProperty("java.awt.headless", "true")
}

// 让插件项目能通过 mavenLocal 引用 image-render（与 api 模块一致）。
// 用法：./gradlew :core:image-render:publishToMavenLocal
// 坐标：top.zoyn.xkbot:image-render:<version>
publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
}
