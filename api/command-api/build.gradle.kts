plugins {
    id("xkbot.api-conventions")
}

dependencies {
    api(project(":api:core-api"))
    api(project(":api:permission-api"))
    api(libs.brigadier)
}
