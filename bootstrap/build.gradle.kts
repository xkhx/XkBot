import java.security.MessageDigest

plugins {
    id("xkbot.java-conventions")
}

// ---------------------------------------------------------------------------
// Bootstrap 自身只用 JDK API（生产代码不引入第三方），所以下面这些 configurations
// **不会**进 bootstrap.jar 的 classpath；它们仅用于让 Gradle 解析出运行期完整依赖图，
// 喂给 generateLibsJson 任务，最终写出 META-INF/xkbot/libs.json。
// ---------------------------------------------------------------------------

// 框架运行期必备依赖（直接列出，传递依赖由 Gradle 解析）
val xkbotRuntime by configurations.creating {
    isCanBeResolved = true
    isCanBeConsumed = false
}

dependencies {
    // 仅测试用到 JUnit；生产代码必须只用 JDK API
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)

    // ---- 框架运行期依赖（最终在 libs.json 里展开为完整传递图） ----
    // Kotlin 与协程
    xkbotRuntime(libs.kotlin.stdlib)
    xkbotRuntime(libs.kotlin.reflect)              // Hoplite 反射 data class 必需
    xkbotRuntime(libs.jetbrains.annotations)
    xkbotRuntime(libs.kotlinx.coroutines.core)
    xkbotRuntime(libs.kotlinx.coroutines.jdk8)
    xkbotRuntime(libs.kotlinx.coroutines.slf4j)
    xkbotRuntime(libs.kotlinx.serialization.core)
    xkbotRuntime(libs.kotlinx.serialization.json)
    // CBOR：cooldown-impl 持久化 FixedWindowSnapshot 用 CBOR 编码（PLAN §6.5.6）
    xkbotRuntime(libs.kotlinx.serialization.cbor)

    // Ktor 全套（CIO 客户端 + WebSocket + 反向 ws 服务端占位）
    xkbotRuntime(libs.ktor.client.core)
    xkbotRuntime(libs.ktor.client.cio)
    xkbotRuntime(libs.ktor.client.websockets)
    xkbotRuntime(libs.ktor.io)
    xkbotRuntime(libs.ktor.utils)
    xkbotRuntime(libs.ktor.events)
    xkbotRuntime(libs.ktor.http)
    xkbotRuntime(libs.ktor.http.cio)
    xkbotRuntime(libs.ktor.network)
    xkbotRuntime(libs.ktor.network.tls)
    xkbotRuntime(libs.ktor.websockets)
    xkbotRuntime(libs.ktor.websocket.serialization)

    // 配置
    xkbotRuntime(libs.hoplite.core)
    xkbotRuntime(libs.hoplite.hocon)
    xkbotRuntime(libs.typesafe.config)

    // 存储 + 缓存
    xkbotRuntime(libs.hikari)
    xkbotRuntime(libs.h2)
    xkbotRuntime(libs.exposed.core)
    xkbotRuntime(libs.exposed.jdbc)
    xkbotRuntime(libs.flyway.core)
    xkbotRuntime(libs.caffeine)
    // Flyway 11 强制依赖（pom 标 compile，但部分被 typesafe-config 拉低版本，强制对齐）
    xkbotRuntime(libs.jackson.core)
    xkbotRuntime(libs.jackson.annotations)
    xkbotRuntime(libs.jackson.databind)
    xkbotRuntime(libs.jackson.dataformat.toml)
    xkbotRuntime(libs.jackson.datatype.jsr310)
    xkbotRuntime(libs.antlr.runtime)
    // commons-text/commons-lang3 是 Flyway 的 optional，但实际启动时 ConfigurationExtension
    // 会用到，显式拉过来避免运行期才发现缺类
    xkbotRuntime(libs.commons.text)
    xkbotRuntime(libs.commons.lang3)

    // 命令
    xkbotRuntime(libs.brigadier)

    // 日志
    xkbotRuntime(libs.slf4j.api)
    xkbotRuntime(libs.logback.classic)
    xkbotRuntime(libs.logback.core)

    // 命令行
    xkbotRuntime(libs.clikt)
}

// 可选依赖直接以坐标形式列出，不走 Gradle resolve（LP 在 nexus.lucko.me 没有标准 pom，
// 让 bootstrap 在用户启用 luckperms 时再按 enabledWhen 自行下载）。
val optionalDependencies: List<Map<String, String>> = listOf(
    mapOf(
        "coords" to "me.lucko.luckperms:luckperms-common:${libs.versions.luckperms.common.get()}",
        "enabledWhen" to "permission.provider == luckperms",
    ),
)

// ---------------------------------------------------------------------------
// generateLibsJson：把 xkbotRuntime 配置解析出的完整依赖图（含 group/name/version 与 jar 文件）
// 写入 build/generated/resources/META-INF/xkbot/libs.json，附 SHA-256。顶层固定字段从 libs.template.json 读取。
//
// 对应 PLAN 第 5.2 / 5.3 节："libs.json 由 Gradle 任务从版本目录生成并附 SHA-256，bootstrap 只用 JDK 解析"。
// ---------------------------------------------------------------------------

abstract class GenerateLibsJsonTask : DefaultTask() {

    @get:InputFile
    abstract val template: RegularFileProperty

    @get:InputFiles
    abstract val mandatoryArtifacts: ConfigurableFileCollection

    @get:Internal
    abstract val mandatoryConfiguration: Property<Configuration>

    /**
     * 可选依赖坐标列表。
     *
     * 每条 entry 形如 `{"coords": "g:n:v", "enabledWhen": "permission.provider == xx"}`。
     * 这些依赖不走 Gradle resolve，只把坐标和 enabledWhen 写进 libs.json，让 bootstrap 在
     * 满足条件时按需下载（未启用就跳过）。SHA-256 字段留空字符串。
     */
    @get:Input
    abstract val optionalCoordinates: ListProperty<Map<String, String>>

    @get:OutputFile
    abstract val outputFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val mandatoryDeps = collectMandatory(mandatoryConfiguration.get())
        val optionalDeps = optionalCoordinates.get().map {
            DependencyEntry(
                coords = requireNotNull(it["coords"]) { "可选依赖缺少 coords: $it" },
                sha256 = "",
                optional = true,
                enabledWhen = it["enabledWhen"],
            )
        }
        val all = mandatoryDeps + optionalDeps

        val templateText = template.get().asFile.readText(Charsets.UTF_8)
        val depsJson = renderDependencies(all)
        val finalText = templateText.replace("\"__DEPENDENCIES__\"", depsJson)

        val outFile = outputFile.get().asFile
        outFile.parentFile.mkdirs()
        outFile.writeText(finalText, Charsets.UTF_8)
        logger.lifecycle("已生成 {} ({} 个依赖：{} 必需 + {} 可选)",
            outFile, all.size, mandatoryDeps.size, optionalDeps.size)
    }

    private data class DependencyEntry(
        val coords: String,
        val sha256: String,
        val optional: Boolean,
        val enabledWhen: String?,
    )

    private fun collectMandatory(configuration: Configuration): List<DependencyEntry> {
        val artifacts = configuration.resolvedConfiguration.resolvedArtifacts
        return artifacts
            .map { artifact ->
                val id = artifact.moduleVersion.id
                DependencyEntry(
                    coords = "${id.group}:${id.name}:${id.version}",
                    sha256 = sha256(artifact.file),
                    optional = false,
                    enabledWhen = null,
                )
            }
            .sortedBy { it.coords }
    }

    private fun sha256(file: java.io.File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun renderDependencies(entries: List<DependencyEntry>): String {
        val builder = StringBuilder()
        builder.append('[').append('\n')
        entries.forEachIndexed { index, entry ->
            builder.append("    {")
            builder.append("\"coords\": \"").append(entry.coords).append("\", ")
            builder.append("\"sha256\": \"").append(entry.sha256).append("\"")
            if (entry.optional) {
                builder.append(", \"optional\": true")
                entry.enabledWhen?.let {
                    builder.append(", \"enabledWhen\": \"").append(escapeJsonString(it)).append("\"")
                }
            }
            builder.append("}")
            if (index < entries.size - 1) builder.append(',')
            builder.append('\n')
        }
        builder.append("  ]")
        return builder.toString()
    }

    private fun escapeJsonString(value: String): String =
        value.replace("\\", "\\\\").replace("\"", "\\\"")
}

val generatedResourcesDir = layout.buildDirectory.dir("generated/resources/libs-json")

val generateLibsJson by tasks.registering(GenerateLibsJsonTask::class) {
    group = "xkbot"
    description = "从 versions.toml 解析的运行期依赖生成 libs.json + SHA-256"
    template.set(layout.projectDirectory.file("src/main/resources/META-INF/xkbot/libs.template.json"))
    mandatoryConfiguration.set(xkbotRuntime)
    mandatoryArtifacts.from(xkbotRuntime)
    optionalCoordinates.set(optionalDependencies)
    outputFile.set(generatedResourcesDir.map { it.file("META-INF/xkbot/libs.json") })
}

// 把生成目录加进 main sourceSet resources，让 processResources 包含它
sourceSets.named("main") {
    resources.srcDir(generatedResourcesDir)
}

tasks.named("processResources") {
    dependsOn(generateLibsJson)
}

tasks.jar {
    archiveBaseName.set("xkbot-bootstrap")
    manifest {
        attributes(
            "Main-Class" to "top.zoyn.xkbot.bootstrap.Main",
            "Implementation-Version" to project.version,
        )
    }
}
