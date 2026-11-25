plugins {
    id("xkbot.api-conventions")
    kotlin("plugin.serialization")
}

dependencies {
    api(project(":api:core-api"))
    api(project(":api:command-api"))
    api(project(":api:permission-api"))
    api(project(":api:config-api"))
    api(project(":api:storage-api"))
    api(project(":api:web-api"))
    // QQ 官方 Bot 的插件侧接口（QqOfficialIds / QqGroupAdmin / QqSegments / 专有事件）；
    // 外部插件只依赖 plugin-api 即可拿到，无需额外声明坐标。
    api(project(":api:qqbot-api"))
    // 聊天历史只读查询接口（ChatHistoryService 及模型）；同样随 plugin-api 透传
    api(project(":api:history-api"))

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
