plugins {
    id("xkbot.api-conventions")
}

// 纯接口模块（DESIGN §3.3）：不依赖 Ktor / kotlinx.serialization，插件通过 plugin-api 透传使用。
dependencies {
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
