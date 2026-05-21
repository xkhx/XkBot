plugins {
    id("xkbot.api-conventions")
}

dependencies {
    api(project(":api:core-api"))
    // Exposed ORM 暴露给插件：插件可直接用 Table / SchemaUtils / transaction 等
    api(libs.exposed.core)
    api(libs.exposed.jdbc)
}
