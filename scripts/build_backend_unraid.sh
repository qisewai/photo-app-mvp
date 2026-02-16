#!/usr/bin/env bash
set -euo pipefail

# 本地构建脚本：生成 Linux x86_64 可执行文件并复制到 dist 目录
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
BACKEND_DIR="${PROJECT_ROOT}/backend"
WEB_ADMIN_DIR="${PROJECT_ROOT}/web-admin"
WEB_DIST_DIR="${WEB_ADMIN_DIR}/dist"
BACKEND_WEB_DIST_DIR="${BACKEND_DIR}/web_dist"
DIST_DIR="${PROJECT_ROOT}/dist"
PHOTO_FORCE_WEB_INSTALL="${PHOTO_FORCE_WEB_INSTALL:-0}"
PHOTO_SKIP_WEB_INSTALL="${PHOTO_SKIP_WEB_INSTALL:-0}"
PHOTO_NPM_REGISTRY="${PHOTO_NPM_REGISTRY:-}"

if ! command -v cargo >/dev/null 2>&1; then
  echo "未检测到 cargo，请先安装 Rust 工具链。"
  exit 1
fi

if ! command -v npm >/dev/null 2>&1; then
  echo "未检测到 npm，请先安装 Node.js（用于构建管理后台前端）。"
  exit 1
fi

NODE_MAJOR="$(node -v | sed -E 's/^v([0-9]+).*/\1/')"
if [[ "${NODE_MAJOR}" -ge 25 ]]; then
  echo "提示：检测到 Node.js v${NODE_MAJOR}，在部分环境中前端依赖安装可能触发 esbuild EPERM。"
  echo "建议使用 Node.js 20/22 LTS，或先安装好依赖后通过 PHOTO_SKIP_WEB_INSTALL=1 复用。"
fi

echo "开始构建 Web 管理页（React + Vite）..."
cd "${WEB_ADMIN_DIR}"

NPM_EXTRA_ARGS=()
if [[ -n "${PHOTO_NPM_REGISTRY}" ]]; then
  NPM_EXTRA_ARGS+=(--registry "${PHOTO_NPM_REGISTRY}")
  echo "使用前端依赖源: ${PHOTO_NPM_REGISTRY}"
fi

if [[ "${PHOTO_SKIP_WEB_INSTALL}" == "1" ]]; then
  echo "已设置 PHOTO_SKIP_WEB_INSTALL=1，跳过前端依赖安装。"
elif [[ "${PHOTO_FORCE_WEB_INSTALL}" == "1" || ! -d "${WEB_ADMIN_DIR}/node_modules" ]]; then
  echo "安装前端依赖..."
  if [[ -f "${WEB_ADMIN_DIR}/package-lock.json" ]]; then
    npm ci "${NPM_EXTRA_ARGS[@]}"
  else
    npm install "${NPM_EXTRA_ARGS[@]}"
  fi
else
  echo "检测到已有 node_modules，跳过依赖安装（可设 PHOTO_FORCE_WEB_INSTALL=1 强制重装）。"
fi

npm run build

echo "同步 Web 构建产物到后端嵌入目录..."
rm -rf "${BACKEND_WEB_DIST_DIR}"
mkdir -p "${BACKEND_WEB_DIST_DIR}"
cp -r "${WEB_DIST_DIR}/." "${BACKEND_WEB_DIST_DIR}/"

echo "开始构建 Rust 后端（release）..."
cd "${BACKEND_DIR}"
cargo build --release

mkdir -p "${DIST_DIR}"
cp "${BACKEND_DIR}/target/release/photo-backend" "${DIST_DIR}/photo-backend-linux-x86_64"
chmod +x "${DIST_DIR}/photo-backend-linux-x86_64"

echo "构建完成：${DIST_DIR}/photo-backend-linux-x86_64"
