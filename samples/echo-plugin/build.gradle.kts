plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    // 仅依赖 plugin-api：它通过 api(...) 透传所有 API 模块、DSL（command-api）、coroutines、
    // serialization、slf4j-api、brigadier。插件 jar 因此不需要直接依赖任何 core/ 实现模块。
    compileOnly(project(":api:plugin-api"))
}

tasks.jar {
    archiveBaseName.set("echo-plugin")
}
