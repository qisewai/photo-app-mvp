#!/usr/bin/env bash
set -euo pipefail

# 本地构建脚本：生成 Linux x86_64 可执行文件并复制到 dist 目录
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
BACKEND_DIR="${PROJECT_ROOT}/backend"
DIST_DIR="${PROJECT_ROOT}/dist"

if ! command -v cargo >/dev/null 2>&1; then
  echo "未检测到 cargo，请先安装 Rust 工具链。"
  exit 1
fi

echo "开始构建 Rust 后端（release）..."
cd "${BACKEND_DIR}"
cargo build --release

mkdir -p "${DIST_DIR}"
cp "${BACKEND_DIR}/target/release/photo-backend" "${DIST_DIR}/photo-backend-linux-x86_64"
chmod +x "${DIST_DIR}/photo-backend-linux-x86_64"

echo "构建完成：${DIST_DIR}/photo-backend-linux-x86_64"
