pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // LuckPerms 通过 scripts/setup-luckperms.cmd 发布到 ~/.m2，仅限定 LP
        // 自身坐标，避免 mavenLocal 命中其他陈旧或意外构件。
        mavenLocal {
            content {
                includeGroup("net.luckperms")
                includeGroup("me.lucko.luckperms")
            }
        }
        mavenCentral()
        // Mojang Brigadier 仓库
        maven("https://libraries.minecraft.net/")
        // Skiko（Tavolo 图片渲染依赖）发布在 JetBrains compose 仓库
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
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
    "api:web-api",
    "api:qqbot-api",
    "api:history-api",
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
    "core:web-console",
    "core:image-render",
    "core:history-impl",
)

// 权限：LuckPerms 适配器（独立模块）
include("permission-luckperms")

// 协议层
include(
    "protocol:protocol-common",
    "protocol:protocol-onebot11",
    "protocol:protocol-qqbot",
)

// 启动入口
include("app")

// 示例插件
include("samples:echo-plugin")
include("samples:custom-page-plugin")

enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
