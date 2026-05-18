#!/usr/bin/env bash
#
# XkBot — LuckPerms 本机 publish 引导脚本
#
# 作用：
#   1. 拉取 / 更新 vendor/luckperms-upstream submodule
#   2. 验证 submodule HEAD 是否锁定到预期 commit
#   3. 调用 LP 自带 gradle wrapper，配合 init script 把 :api / :common /
#      :common:loader-utils 发布到 ~/.m2
#
# 触发条件：首次 onboard 或 LP commit 升级后。
#
# 不在此脚本中处理：
#   - CI 缓存策略（由各 workflow 自行决定）
#   - 跨平台 PowerShell / cmd 包装（见同目录 setup-luckperms.cmd）
#
set -euo pipefail

cd "$(dirname "$0")/.."
REPO_ROOT="$(pwd)"

PINNED_REF="v5.5"
SUBMODULE_PATH="vendor/luckperms-upstream"
INIT_SCRIPT="$REPO_ROOT/scripts/luckperms-publish.init.gradle"

echo "[setup-luckperms] repo root: $REPO_ROOT"

# 1. submodule
echo "[setup-luckperms] ensuring submodule '$SUBMODULE_PATH'"
git submodule update --init --recursive "$SUBMODULE_PATH"

# 2. pin sanity check
EXPECTED_COMMIT="$(cd "$SUBMODULE_PATH" && git rev-parse "${PINNED_REF}^{commit}")"
ACTUAL_COMMIT="$(cd "$SUBMODULE_PATH" && git rev-parse HEAD)"
if [ "$ACTUAL_COMMIT" != "$EXPECTED_COMMIT" ]; then
    echo "[setup-luckperms] WARN: HEAD ($ACTUAL_COMMIT) != tag $PINNED_REF ($EXPECTED_COMMIT)"
    echo "[setup-luckperms] continuing with whatever HEAD is at — versions may differ from PLAN.md"
fi

# 3. publish
echo "[setup-luckperms] publishing LuckPerms artifacts to ~/.m2"
cd "$SUBMODULE_PATH"

GRADLEW="./gradlew"
if [ ! -x "$GRADLEW" ]; then
    GRADLEW="sh ./gradlew"
fi

# --configure-on-demand: 跳过 bukkit/fabric/forge/neoforge/sponge/nukkit/velocity/
#  standalone 等无关子项目的配置阶段，避免它们 plugin classpath（fabric-loom /
#  forgegradle / moddevgradle 等）的解析失败影响 :api / :common 的 publish。
$GRADLEW \
    --init-script "$INIT_SCRIPT" \
    --no-daemon \
    --configure-on-demand \
    -x test \
    :api:publishToMavenLocal \
    :common:publishToMavenLocal \
    ':common:loader-utils:publishToMavenLocal'

echo
echo "[setup-luckperms] done. Published artifacts:"
echo "  net.luckperms:api:5.5"
echo "  me.lucko.luckperms:common:5.5-SNAPSHOT"
echo "  me.lucko.luckperms:common-loader-utils:5.5-SNAPSHOT"
