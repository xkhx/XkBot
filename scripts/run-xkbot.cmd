@echo off
rem ============================================================================
rem XkBot launch script (Windows cmd UTF-8 friendly)
rem
rem 1. chcp 65001 switches the current cmd console to UTF-8 so that Chinese
rem    log output (which JDK 21 emits as UTF-8 bytes by default) does not get
rem    rendered through GBK and turn into garbage. Windows Terminal /
rem    PowerShell / Git Bash already use UTF-8 natively and can run the
rem    bootstrap jar directly without this script.
rem 2. All CLI arguments are forwarded to the bootstrap jar.
rem
rem Usage:
rem    cd build\runtime  (or wherever you deploy)
rem    run-xkbot.cmd
rem    run-xkbot.cmd --framework-dir framework --config config.conf
rem
rem NOTE: keep this file ASCII-only outside of `echo ...` lines.
rem cmd's `rem` parser stops at certain characters (the EM DASH U+2014
rem in particular caused 'unrecognized command' errors in earlier versions);
rem chcp 65001 only affects display, not parser tokenization.
rem ============================================================================

setlocal
chcp 65001 >NUL

rem Locate bootstrap jar, exit if missing
set "BOOT_JAR="
for %%F in ("%~dp0xkbot-bootstrap-*.jar") do set "BOOT_JAR=%%~fF"
if "%BOOT_JAR%"=="" (
    echo [run-xkbot] 未找到 xkbot-bootstrap-*.jar 于 %~dp0，请先在仓库根执行 gradlew assembleRuntime
    exit /b 3
)

rem Detect LuckPerms runtime; missing -> noop fallback at startup, just print a hint here.
rem Do NOT block startup, the user might intentionally want noop mode.
set "LP_COMMON="
for %%F in ("%~dp0framework\luckperms-common-*.jar") do set "LP_COMMON=%%~fF"
if "%LP_COMMON%"=="" (
    echo [run-xkbot] framework\ 下未发现 LuckPerms 运行时 luckperms-common-*.jar
    echo [run-xkbot] permission.provider=luckperms 配置将退回 noop
    echo [run-xkbot] 启用 LP: 在主仓跑 scripts\setup-luckperms.cmd 后再 gradlew assembleRuntime
)

java -jar "%BOOT_JAR%" %*
