#!/usr/bin/env bash
# ============================================================================
# XkBot 启动脚本（Linux / macOS / Git Bash 友好版）
#
# 主要透传命令行参数给 bootstrap。Linux / macOS 终端原生 UTF-8，无需手工
# 设置 code page；Windows Git Bash 同理。如果你在 Windows cmd 上跑，请用
# scripts/run-xkbot.cmd（先 chcp 65001 再启动）。
#
# 用法：
#    cd build/runtime  (或者你的部署目录)
#    ./run-xkbot.sh
#    ./run-xkbot.sh --framework-dir framework --config config.conf
# ============================================================================

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

BOOT_JAR=$(ls "${SCRIPT_DIR}"/xkbot-bootstrap-*.jar 2>/dev/null | head -n 1 || true)
if [[ -z "${BOOT_JAR}" ]]; then
    echo "[run-xkbot] 未找到 xkbot-bootstrap-*.jar 于 ${SCRIPT_DIR}" >&2
    echo "[run-xkbot] 请先在仓库根执行：./gradlew assembleRuntime" >&2
    exit 3
fi

exec java -Dfile.encoding=UTF-8 -Duser.language=zh -Duser.country=CN -jar "${BOOT_JAR}" "$@"
