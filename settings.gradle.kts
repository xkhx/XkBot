pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        // LuckPerms 自身仓库
        maven("https://nexus.lucko.me/repository/maven-public/")
        // Mojang Brigadier 仓库
        maven("https://libraries.minecraft.net/")
    }
}

rootProject.name = "XkBot"

// Bootstrap（Java 21 单 jar）
include("bootstrap")

// API 层
include(
    "api:core-api",
    "api:command-api",
    "api:permission-api",
    "api:config-api",
    "api:plugin-api",
    "api:storage-api",
)

// 核心实现层
include(
    "core:core-impl",
    "core:command-brigadier",
    "core:console-impl",
    "core:permission-core",
    "core:config-impl",
    "core:cooldown-impl",
    "core:plugin-loader",
    "core:storage-impl",
)

// 权限：LuckPerms 适配器（独立模块）
include("permission-luckperms")

// 协议层
include(
    "protocol:protocol-common",
    "protocol:protocol-onebot11",
)

// 启动入口
include("app")

// 示例插件
include("samples:echo-plugin")

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
