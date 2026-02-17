#!/usr/bin/env bash
set -euo pipefail

# 轻量更新脚本：仅上传 docker compose 文件并在 Unraid 执行 up -d
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

UNRAID_HOST="${UNRAID_HOST:-}"
UNRAID_USER="${UNRAID_USER:-root}"
UNRAID_APP_DIR="${UNRAID_APP_DIR:-/mnt/user/appdata/photo-app}"
LOCAL_COMPOSE_FILE="${LOCAL_COMPOSE_FILE:-${PROJECT_ROOT}/scripts/docker-compose.unraid.yml}"
REMOTE_COMPOSE_FILE="${REMOTE_COMPOSE_FILE:-${UNRAID_APP_DIR}/docker-compose.yml}"

# 设为 0 时只上传，不执行 compose up
AUTO_UP="${AUTO_UP:-1}"

require_cmd() {
  local cmd="$1"
  if ! command -v "${cmd}" >/dev/null 2>&1; then
    echo "缺少命令：${cmd}"
    exit 1
  fi
}

require_cmd ssh
require_cmd scp

if [[ -z "${UNRAID_HOST}" ]]; then
  echo "请设置 UNRAID_HOST，例如：UNRAID_HOST=192.168.1.10"
  exit 1
fi

if [[ ! -f "${LOCAL_COMPOSE_FILE}" ]]; then
  echo "未找到本地 compose 文件：${LOCAL_COMPOSE_FILE}"
  exit 1
fi

echo "1/3 上传 compose 文件到 Unraid"
ssh "${UNRAID_USER}@${UNRAID_HOST}" "mkdir -p '${UNRAID_APP_DIR}'"
scp "${LOCAL_COMPOSE_FILE}" "${UNRAID_USER}@${UNRAID_HOST}:${REMOTE_COMPOSE_FILE}"

if [[ "${AUTO_UP}" != "1" ]]; then
  echo "2/3 已完成上传（AUTO_UP=0，跳过容器重启）"
  echo "远端文件：${REMOTE_COMPOSE_FILE}"
  exit 0
fi

echo "2/3 在 Unraid 重启 compose 服务"
ssh "${UNRAID_USER}@${UNRAID_HOST}" bash -s -- "${REMOTE_COMPOSE_FILE}" <<'REMOTE_EOF'
set -euo pipefail
compose_file="$1"

if docker compose version >/dev/null 2>&1; then
  compose_cmd=(docker compose)
elif command -v docker-compose >/dev/null 2>&1; then
  compose_cmd=(docker-compose)
else
  echo "Unraid 上未检测到 docker compose / docker-compose"
  exit 1
fi

"${compose_cmd[@]}" -f "${compose_file}" up -d --remove-orphans
REMOTE_EOF

echo "3/3 完成：http://${UNRAID_HOST}:8080/admin"
