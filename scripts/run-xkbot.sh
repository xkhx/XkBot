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

# LP 运行时检测：缺 framework/luckperms-common-*.jar 提前提示，免得 LP 静默退化到 noop。
# 不阻断启动——用户可能就是想跑 noop 模式。
if ! ls "${SCRIPT_DIR}"/framework/luckperms-common-*.jar >/dev/null 2>&1; then
    echo "[run-xkbot] 注意：framework/ 下未发现 LuckPerms 运行时（luckperms-common-*.jar）" >&2
    echo "[run-xkbot] 配置 permission.provider=luckperms 时会退回 noop（无法 setPermission）" >&2
    echo "[run-xkbot] 启用 LP：在主仓跑 scripts/setup-luckperms.sh，再 ./gradlew assembleRuntime" >&2
fi

exec java -Dfile.encoding=UTF-8 -Duser.language=zh -Duser.country=CN -jar "${BOOT_JAR}" "$@"
