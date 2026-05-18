@echo off
rem XkBot - LuckPerms local publish helper (Windows cmd wrapper)
rem
rem Equivalent to setup-luckperms.sh; uses LP's own gradlew.bat to run
rem publishToMavenLocal for :api / :common / :common:loader-utils.
rem Requires git + JDK 21 on PATH.

setlocal EnableExtensions EnableDelayedExpansion

set "REPO_ROOT=%~dp0.."
pushd "%REPO_ROOT%" >nul
set "REPO_ROOT=%CD%"

set "PINNED_REF=v5.5"
set "SUBMODULE_PATH=vendor\luckperms-upstream"
set "INIT_SCRIPT=%REPO_ROOT%\scripts\luckperms-publish.init.gradle"

echo [setup-luckperms] repo root: %REPO_ROOT%
echo [setup-luckperms] ensuring submodule '%SUBMODULE_PATH%'
git submodule update --init --recursive "%SUBMODULE_PATH%"
if errorlevel 1 goto :fail

pushd "%SUBMODULE_PATH%" >nul
for /f "delims=" %%i in ('git rev-parse "%PINNED_REF%^{commit}"') do set "EXPECTED_COMMIT=%%i"
for /f "delims=" %%i in ('git rev-parse HEAD') do set "ACTUAL_COMMIT=%%i"
if /i not "%ACTUAL_COMMIT%"=="%EXPECTED_COMMIT%" (
    echo [setup-luckperms] WARN: HEAD ^(%ACTUAL_COMMIT%^) != tag %PINNED_REF% ^(%EXPECTED_COMMIT%^)
    echo [setup-luckperms] continuing with whatever HEAD is at -- versions may differ from PLAN.md
)

echo [setup-luckperms] publishing LuckPerms artifacts to ~/.m2

rem --configure-on-demand skips bukkit/fabric/forge/neoforge/sponge/nukkit/
rem velocity/standalone subprojects so their plugin classpath (fabric-loom,
rem forgegradle, moddevgradle, etc.) is not resolved. This avoids unrelated
rem network failures on plugins.gradle.org from blocking our :api/:common
rem publish.
call gradlew.bat ^
    --init-script "%INIT_SCRIPT%" ^
    --no-daemon ^
    --configure-on-demand ^
    -x test ^
    :api:publishToMavenLocal ^
    :common:publishToMavenLocal ^
    :common:loader-utils:publishToMavenLocal
if errorlevel 1 goto :fail
popd >nul

echo.
echo [setup-luckperms] done. Published artifacts:
echo   net.luckperms:api:5.5
echo   me.lucko.luckperms:common:5.5-SNAPSHOT
echo   me.lucko.luckperms:common-loader-utils:5.5-SNAPSHOT
popd >nul
endlocal
exit /b 0

:fail
echo [setup-luckperms] FAILED
popd >nul
endlocal
exit /b 1
