#!/usr/bin/env bash
# 把 preview-src/ 下按序号命名的片段拼接为单文件 preview.html。
# 片段只为便于编辑而拆分；产物不依赖任何外部资源，可直接双击在浏览器打开。
set -euo pipefail
cd "$(dirname "$0")"
LC_ALL=C cat preview-src/*.html > preview.html
echo "已生成 $(pwd)/preview.html（$(wc -l < preview.html) 行，$(wc -c < preview.html) 字节）"
