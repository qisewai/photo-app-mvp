#!/usr/bin/env bash
set -euo pipefail

# Unraid 启动脚本：支持后台运行、防重复启动、日志输出
APP_HOME="${UNRAID_APP_DIR:-/mnt/user/appdata/photo-app}"
BIN_PATH="${BIN_PATH:-${APP_HOME}/bin/photo-backend}"
PID_FILE="${PID_FILE:-${APP_HOME}/photo-backend.pid}"
LOG_FILE="${LOG_FILE:-${APP_HOME}/logs/backend.log}"

# 把 app 目录下的 bin 放到 PATH 前面，便于优先使用本地安装的 ffmpeg/magick
export PATH="${APP_HOME}/bin:${PATH}"

PHOTO_BIND_ADDR="${PHOTO_BIND_ADDR:-0.0.0.0:8080}"
PHOTO_DB_PATH="${PHOTO_DB_PATH:-${APP_HOME}/db/photo.db}"
PHOTO_ROOT_DIR="${PHOTO_ROOT_DIR:-/mnt/user/photos}"
PHOTO_PREVIEW_CACHE_DIR="${PHOTO_PREVIEW_CACHE_DIR:-${APP_HOME}/preview_cache}"
PHOTO_ADMIN_USER="${PHOTO_ADMIN_USER:-admin}"
PHOTO_ADMIN_PASS="${PHOTO_ADMIN_PASS:-admin123}"

if [[ ! -x "${BIN_PATH}" ]]; then
  echo "可执行文件不存在或不可执行：${BIN_PATH}"
  exit 1
fi

mkdir -p "${APP_HOME}" "${APP_HOME}/db" "${APP_HOME}/logs" "${PHOTO_PREVIEW_CACHE_DIR}"

if [[ -f "${PID_FILE}" ]]; then
  OLD_PID="$(cat "${PID_FILE}" 2>/dev/null || true)"
  if [[ -n "${OLD_PID}" ]] && kill -0 "${OLD_PID}" >/dev/null 2>&1; then
    echo "photo-backend 已在运行，PID=${OLD_PID}"
    exit 0
  fi
fi

echo "启动 photo-backend..."
nohup env \
  PHOTO_BIND_ADDR="${PHOTO_BIND_ADDR}" \
  PHOTO_DB_PATH="${PHOTO_DB_PATH}" \
  PHOTO_ROOT_DIR="${PHOTO_ROOT_DIR}" \
  PHOTO_PREVIEW_CACHE_DIR="${PHOTO_PREVIEW_CACHE_DIR}" \
  PHOTO_ADMIN_USER="${PHOTO_ADMIN_USER}" \
  PHOTO_ADMIN_PASS="${PHOTO_ADMIN_PASS}" \
  "${BIN_PATH}" >> "${LOG_FILE}" 2>&1 &

NEW_PID=$!
echo "${NEW_PID}" > "${PID_FILE}"

echo "启动完成，PID=${NEW_PID}"
echo "管理页面：http://<UNRAID_IP>:8080/admin"
