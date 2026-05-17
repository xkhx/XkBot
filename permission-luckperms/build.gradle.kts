plugins {
    id("xkbot.kotlin-conventions")
}

dependencies {
    api(project(":api:permission-api"))
    implementation(libs.slf4j.api)
    implementation(libs.kotlinx.coroutines.core)

    // LuckPerms-common 在 PLAN 里锁版本 5.5.42。当前为占位骨架，未使用 LP 类。
    // 真正接入（M6b）时再改为 implementation 或 compileOnly，并由 bootstrap 在运行时按需下载。
    // compileOnly(libs.luckperms.common)
}
