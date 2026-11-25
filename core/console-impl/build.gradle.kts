plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    api(project(":api:command-api"))
    api(project(":api:core-api"))
    implementation(project(":api:permission-api"))
    implementation(project(":api:plugin-api"))
    // /history 命令需要 ConversationKey 等历史 API 类型
    implementation(project(":api:history-api"))
    implementation(project(":core:command-brigadier"))

    implementation(libs.brigadier)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.slf4j.api)
    implementation(libs.jline.terminal)
    implementation(libs.jline.terminal.jansi)
    implementation(libs.jline.reader)

    testImplementation(libs.junit.jupiter)
    // /perm 命令用真实 xkperm admin（H2）验证，不走假实现
    testImplementation(project(":core:permission-xkperm"))
    testRuntimeOnly(libs.junit.platform.launcher)
}
