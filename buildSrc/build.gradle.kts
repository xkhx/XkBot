plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    gradlePluginPortal()
}

// 让 buildSrc 中的预编译脚本可以引用 kotlin("jvm") / kotlin("plugin.serialization")。
// 通过 plugin marker 引入的版本要与 settings 中 pluginManagement 解析的一致；
// 这里使用 Gradle 内嵌的 Kotlin 版本（embeddedKotlinVersion），保证 buildSrc 与子项目共用同一份 KGP。
dependencies {
    implementation("org.jetbrains.kotlin.jvm:org.jetbrains.kotlin.jvm.gradle.plugin:$embeddedKotlinVersion")
    implementation("org.jetbrains.kotlin.plugin.serialization:org.jetbrains.kotlin.plugin.serialization.gradle.plugin:$embeddedKotlinVersion")
}
