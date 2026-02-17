#!/usr/bin/env bash
set -euo pipefail

# 本机一键调试脚本：
# - 自动安装前端依赖（可关闭）
# - 同时启动 backend(cargo run) + web-admin(dev server)
# - Ctrl+C 时自动清理两个进程

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
BACKEND_DIR="${PROJECT_ROOT}/backend"
WEB_ADMIN_DIR="${PROJECT_ROOT}/web-admin"

PHOTO_BIND_ADDR="${PHOTO_BIND_ADDR:-127.0.0.1:8080}"
PHOTO_DB_PATH="${PHOTO_DB_PATH:-${BACKEND_DIR}/photo.db}"
PHOTO_ROOT_DIR="${PHOTO_ROOT_DIR:-${BACKEND_DIR}/data}"
PHOTO_PREVIEW_CACHE_DIR="${PHOTO_PREVIEW_CACHE_DIR:-${BACKEND_DIR}/preview_cache}"
PHOTO_ADMIN_USER="${PHOTO_ADMIN_USER:-admin}"
PHOTO_ADMIN_PASS="${PHOTO_ADMIN_PASS:-admin123}"
PHOTO_PUBLIC_USER="${PHOTO_PUBLIC_USER:-public}"
PHOTO_PUBLIC_PASS="${PHOTO_PUBLIC_PASS:-public123}"

WEB_HOST="${WEB_HOST:-127.0.0.1}"
WEB_PORT="${WEB_PORT:-5173}"
WEB_PM="${WEB_PM:-auto}" # auto/pnpm/npm
SKIP_WEB_INSTALL="${SKIP_WEB_INSTALL:-0}"
FORCE_WEB_INSTALL="${FORCE_WEB_INSTALL:-0}"

require_cmd() {
  local cmd="$1"
  if ! command -v "${cmd}" >/dev/null 2>&1; then
    echo "缺少命令：${cmd}"
    exit 1
  fi
}

require_cmd cargo
require_cmd node

resolve_web_pm() {
  if [[ "${WEB_PM}" == "pnpm" ]]; then
    echo "pnpm"
    return
  fi
  if [[ "${WEB_PM}" == "npm" ]]; then
    echo "npm"
    return
  fi

  # auto 模式优先 pnpm，再退回 npm
  if command -v pnpm >/dev/null 2>&1; then
    echo "pnpm"
  else
    echo "npm"
  fi
}

WEB_PM_RESOLVED="$(resolve_web_pm)"
if [[ "${WEB_PM_RESOLVED}" == "npm" ]]; then
  require_cmd npm
else
  require_cmd pnpm
fi

install_web_deps_if_needed() {
  if [[ "${SKIP_WEB_INSTALL}" == "1" ]]; then
    echo "已设置 SKIP_WEB_INSTALL=1，跳过前端依赖安装。"
    return
  fi

  if [[ "${FORCE_WEB_INSTALL}" != "1" && -d "${WEB_ADMIN_DIR}/node_modules" ]]; then
    echo "检测到 web-admin/node_modules，跳过依赖安装。"
    return
  fi

  echo "安装前端依赖（${WEB_PM_RESOLVED}）..."
  if [[ "${WEB_PM_RESOLVED}" == "pnpm" ]]; then
    (cd "${WEB_ADMIN_DIR}" && pnpm install)
  else
    if [[ -f "${WEB_ADMIN_DIR}/package-lock.json" ]]; then
      (cd "${WEB_ADMIN_DIR}" && npm ci)
    else
      (cd "${WEB_ADMIN_DIR}" && npm install)
    fi
  fi
}

cleanup() {
  local exit_code=$?
  trap - EXIT INT TERM

  if [[ -n "${WEB_PID:-}" ]] && kill -0 "${WEB_PID}" >/dev/null 2>&1; then
    kill "${WEB_PID}" >/dev/null 2>&1 || true
  fi
  if [[ -n "${BACKEND_PID:-}" ]] && kill -0 "${BACKEND_PID}" >/dev/null 2>&1; then
    kill "${BACKEND_PID}" >/dev/null 2>&1 || true
  fi

  wait "${WEB_PID:-}" >/dev/null 2>&1 || true
  wait "${BACKEND_PID:-}" >/dev/null 2>&1 || true
  exit "${exit_code}"
}
trap cleanup EXIT INT TERM

mkdir -p "${PHOTO_ROOT_DIR}" "${PHOTO_PREVIEW_CACHE_DIR}" "$(dirname "${PHOTO_DB_PATH}")"
install_web_deps_if_needed

echo "启动后端..."
(
  cd "${BACKEND_DIR}"
  PHOTO_BIND_ADDR="${PHOTO_BIND_ADDR}" \
  PHOTO_DB_PATH="${PHOTO_DB_PATH}" \
  PHOTO_ROOT_DIR="${PHOTO_ROOT_DIR}" \
  PHOTO_PREVIEW_CACHE_DIR="${PHOTO_PREVIEW_CACHE_DIR}" \
  PHOTO_ADMIN_USER="${PHOTO_ADMIN_USER}" \
  PHOTO_ADMIN_PASS="${PHOTO_ADMIN_PASS}" \
  PHOTO_PUBLIC_USER="${PHOTO_PUBLIC_USER}" \
  PHOTO_PUBLIC_PASS="${PHOTO_PUBLIC_PASS}" \
  cargo run
) &
BACKEND_PID=$!

echo "启动前端..."
if [[ "${WEB_PM_RESOLVED}" == "pnpm" ]]; then
  (
    cd "${WEB_ADMIN_DIR}"
    pnpm dev --host "${WEB_HOST}" --port "${WEB_PORT}"
  ) &
else
  (
    cd "${WEB_ADMIN_DIR}"
    npm run dev -- --host "${WEB_HOST}" --port "${WEB_PORT}"
  ) &
fi
WEB_PID=$!

echo
echo "本机调试已启动："
echo "- 后端:  http://${PHOTO_BIND_ADDR}"
echo "- 前端:  http://${WEB_HOST}:${WEB_PORT}"
echo "按 Ctrl+C 停止。"
echo

set +e
wait -n "${BACKEND_PID}" "${WEB_PID}"
set -e
