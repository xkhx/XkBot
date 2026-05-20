@echo off
rem ============================================================================
rem XkBot 启动脚本（Windows cmd 友好版）
rem
rem 1. chcp 65001 把当前 cmd console 切到 UTF-8，避免中文日志乱码。
rem    JDK 21 默认 stdout 是 UTF-8 字节，cmd 默认 code page 936(GBK) 解释会
rem    乱码。Windows Terminal / PowerShell / Git Bash 已原生支持 UTF-8 不需要
rem    本脚本，直接 `java -jar xkbot-bootstrap-*.jar` 即可。
rem 2. 透传所有命令行参数给 bootstrap。
rem
rem 用法：
rem    cd build\runtime  (或者你的部署目录)
rem    run-xkbot.cmd
rem    run-xkbot.cmd --framework-dir framework --config config.conf
rem ============================================================================

setlocal
chcp 65001 >NUL

rem 自动找到本目录下的 bootstrap jar；不存在时报错退出
set "BOOT_JAR="
for %%F in ("%~dp0xkbot-bootstrap-*.jar") do set "BOOT_JAR=%%~fF"
if "%BOOT_JAR%"=="" (
    echo [run-xkbot] 未找到 xkbot-bootstrap-*.jar 于 %~dp0
    echo [run-xkbot] 请先在仓库根执行：gradlew assembleRuntime
    exit /b 3
)

rem LP 运行时检测：缺 framework\luckperms-common-*.jar 提前提示，免得 LP 静默退化到 noop。
rem 不阻断启动——用户可能就是想跑 noop 模式。
set "LP_COMMON="
for %%F in ("%~dp0framework\luckperms-common-*.jar") do set "LP_COMMON=%%~fF"
if "%LP_COMMON%"=="" (
    echo [run-xkbot] 注意：framework\ 下未发现 LuckPerms 运行时（luckperms-common-*.jar）
    echo [run-xkbot] 配置 permission.provider=luckperms 时会退回 noop（无法 setPermission）
    echo [run-xkbot] 启用 LP：在主仓跑 scripts\setup-luckperms.cmd，再 gradlew assembleRuntime
)

java -jar "%BOOT_JAR%" %*
