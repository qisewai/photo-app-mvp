#!/usr/bin/env bash
set -euo pipefail

# 一键流程：本地构建镜像 -> docker save -> 上传 Unraid -> docker load -> compose 启动
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
DIST_DIR="${PROJECT_ROOT}/dist"
DOCKERFILE_PATH="${PROJECT_ROOT}/Dockerfile"
COMPOSE_TEMPLATE="${PROJECT_ROOT}/scripts/docker-compose.unraid.yml"

UNRAID_HOST="${UNRAID_HOST:-}"
UNRAID_USER="${UNRAID_USER:-root}"
UNRAID_APP_DIR="${UNRAID_APP_DIR:-/mnt/user/appdata/photo-app}"
UNRAID_PHOTO_DIR="${UNRAID_PHOTO_DIR:-/mnt/user/photos}"
UNRAID_DATA_DIR="${UNRAID_DATA_DIR:-${UNRAID_APP_DIR}}"

IMAGE_NAME="${IMAGE_NAME:-photo-app-mvp}"
IMAGE_TAG="${IMAGE_TAG:-unraid}"
IMAGE_REF="${IMAGE_NAME}:${IMAGE_TAG}"
LOCAL_ARCHIVE="${LOCAL_ARCHIVE:-${DIST_DIR}/${IMAGE_NAME//\//_}-${IMAGE_TAG}.tar}"
REMOTE_ARCHIVE="${UNRAID_APP_DIR}/$(basename "${LOCAL_ARCHIVE}")"
REMOTE_COMPOSE="${UNRAID_APP_DIR}/docker-compose.yml"

PHOTO_APP_PORT="${PHOTO_APP_PORT:-8080}"
TZ_VALUE="${TZ_VALUE:-Asia/Shanghai}"
PHOTO_ADMIN_USER="${PHOTO_ADMIN_USER:-admin}"
PHOTO_ADMIN_PASS="${PHOTO_ADMIN_PASS:-admin123}"
PHOTO_PUBLIC_USER="${PHOTO_PUBLIC_USER:-public}"
PHOTO_PUBLIC_PASS="${PHOTO_PUBLIC_PASS:-public123}"

# 0: 运行后删除对应归档；1: 保留归档。
KEEP_LOCAL_ARCHIVE="${KEEP_LOCAL_ARCHIVE:-1}"
KEEP_REMOTE_ARCHIVE="${KEEP_REMOTE_ARCHIVE:-0}"

require_cmd() {
  local cmd="$1"
  if ! command -v "${cmd}" >/dev/null 2>&1; then
    echo "缺少命令：${cmd}"
    exit 1
  fi
}

require_cmd docker
require_cmd ssh
require_cmd scp

if [[ -z "${UNRAID_HOST}" ]]; then
  echo "请设置 UNRAID_HOST，例如：UNRAID_HOST=192.168.1.10"
  exit 1
fi

if [[ ! -f "${DOCKERFILE_PATH}" ]]; then
  echo "未找到 Dockerfile：${DOCKERFILE_PATH}"
  exit 1
fi

if [[ ! -f "${COMPOSE_TEMPLATE}" ]]; then
  echo "未找到 compose 模板：${COMPOSE_TEMPLATE}"
  exit 1
fi

mkdir -p "${DIST_DIR}"

echo "1/5 本地构建镜像：${IMAGE_REF}"
docker build -f "${DOCKERFILE_PATH}" -t "${IMAGE_REF}" "${PROJECT_ROOT}"

echo "2/5 导出镜像：${LOCAL_ARCHIVE}"
docker save -o "${LOCAL_ARCHIVE}" "${IMAGE_REF}"

echo "3/5 在 Unraid 创建目录并上传文件"
ssh "${UNRAID_USER}@${UNRAID_HOST}" "mkdir -p '${UNRAID_APP_DIR}'"
scp "${LOCAL_ARCHIVE}" "${UNRAID_USER}@${UNRAID_HOST}:${REMOTE_ARCHIVE}"
scp "${COMPOSE_TEMPLATE}" "${UNRAID_USER}@${UNRAID_HOST}:${REMOTE_COMPOSE}"

echo "4/5 在 Unraid 导入镜像并启动容器"
ssh "${UNRAID_USER}@${UNRAID_HOST}" bash -s -- \
  "${IMAGE_REF}" \
  "${REMOTE_ARCHIVE}" \
  "${REMOTE_COMPOSE}" \
  "${UNRAID_DATA_DIR}" \
  "${UNRAID_PHOTO_DIR}" \
  "${PHOTO_APP_PORT}" \
  "${TZ_VALUE}" \
  "${PHOTO_ADMIN_USER}" \
  "${PHOTO_ADMIN_PASS}" \
  "${PHOTO_PUBLIC_USER}" \
  "${PHOTO_PUBLIC_PASS}" \
  "${KEEP_REMOTE_ARCHIVE}" <<'REMOTE_EOF'
set -euo pipefail

image_ref="$1"
remote_archive="$2"
remote_compose="$3"
photo_data_dir="$4"
photo_host_dir="$5"
photo_app_port="$6"
tz_value="$7"
photo_admin_user="$8"
photo_admin_pass="$9"
photo_public_user="${10}"
photo_public_pass="${11}"
keep_remote_archive="${12}"

docker load -i "${remote_archive}"

if docker compose version >/dev/null 2>&1; then
  compose_cmd=(docker compose)
elif command -v docker-compose >/dev/null 2>&1; then
  compose_cmd=(docker-compose)
else
  echo "Unraid 上未检测到 docker compose / docker-compose"
  exit 1
fi

PHOTO_APP_IMAGE="${image_ref}" \
PHOTO_DATA_DIR="${photo_data_dir}" \
PHOTO_HOST_DIR="${photo_host_dir}" \
PHOTO_APP_PORT="${photo_app_port}" \
TZ="${tz_value}" \
PHOTO_ADMIN_USER="${photo_admin_user}" \
PHOTO_ADMIN_PASS="${photo_admin_pass}" \
PHOTO_PUBLIC_USER="${photo_public_user}" \
PHOTO_PUBLIC_PASS="${photo_public_pass}" \
"${compose_cmd[@]}" -f "${remote_compose}" up -d --remove-orphans

if [[ "${keep_remote_archive}" != "1" ]]; then
  rm -f "${remote_archive}"
fi
REMOTE_EOF

echo "5/5 完成"
if [[ "${KEEP_LOCAL_ARCHIVE}" != "1" ]]; then
  rm -f "${LOCAL_ARCHIVE}"
  echo "已删除本地镜像归档：${LOCAL_ARCHIVE}"
fi

echo "部署成功，访问地址：http://${UNRAID_HOST}:${PHOTO_APP_PORT}/admin"
