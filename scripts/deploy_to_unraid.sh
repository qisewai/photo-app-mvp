#!/usr/bin/env bash
set -euo pipefail

# 部署脚本：将本地 dist 可执行文件拷贝到 Unraid
# 使用方式：
# UNRAID_HOST=192.168.1.10 UNRAID_USER=root ./scripts/deploy_to_unraid.sh

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
DIST_BIN="${PROJECT_ROOT}/dist/photo-backend-linux-x86_64"

UNRAID_HOST="${UNRAID_HOST:-}"
UNRAID_USER="${UNRAID_USER:-root}"
UNRAID_APP_DIR="${UNRAID_APP_DIR:-/mnt/user/appdata/photo-app}"
START_SCRIPT="${PROJECT_ROOT}/scripts/unraid_start.sh"
STOP_SCRIPT="${PROJECT_ROOT}/scripts/unraid_stop.sh"
INSTALL_FFMPEG_SCRIPT="${PROJECT_ROOT}/scripts/install_ffmpeg_unraid.sh"

if [[ -z "${UNRAID_HOST}" ]]; then
  echo "请设置 UNRAID_HOST，例如：UNRAID_HOST=192.168.1.10"
  exit 1
fi

if [[ ! -f "${DIST_BIN}" ]]; then
  echo "未找到 ${DIST_BIN}，请先执行 ./scripts/build_backend_unraid.sh"
  exit 1
fi

echo "在 Unraid 上创建目录..."
ssh "${UNRAID_USER}@${UNRAID_HOST}" "mkdir -p '${UNRAID_APP_DIR}/bin' '${UNRAID_APP_DIR}/db' '${UNRAID_APP_DIR}/logs' '${UNRAID_APP_DIR}/scripts'"

echo "上传可执行文件到 Unraid..."
scp "${DIST_BIN}" "${UNRAID_USER}@${UNRAID_HOST}:${UNRAID_APP_DIR}/bin/photo-backend"
scp "${START_SCRIPT}" "${UNRAID_USER}@${UNRAID_HOST}:${UNRAID_APP_DIR}/scripts/unraid_start.sh"
scp "${STOP_SCRIPT}" "${UNRAID_USER}@${UNRAID_HOST}:${UNRAID_APP_DIR}/scripts/unraid_stop.sh"
scp "${INSTALL_FFMPEG_SCRIPT}" "${UNRAID_USER}@${UNRAID_HOST}:${UNRAID_APP_DIR}/scripts/install_ffmpeg_unraid.sh"

ssh "${UNRAID_USER}@${UNRAID_HOST}" "chmod +x '${UNRAID_APP_DIR}/bin/photo-backend' '${UNRAID_APP_DIR}/scripts/unraid_start.sh' '${UNRAID_APP_DIR}/scripts/unraid_stop.sh' '${UNRAID_APP_DIR}/scripts/install_ffmpeg_unraid.sh'"

echo "上传完成：${UNRAID_USER}@${UNRAID_HOST}:${UNRAID_APP_DIR}/bin/photo-backend"
