#!/usr/bin/env bash
set -euo pipefail

# Unraid 停止脚本：根据 pid 文件停止后台服务
APP_HOME="${UNRAID_APP_DIR:-/mnt/user/appdata/photo-app}"
PID_FILE="${PID_FILE:-${APP_HOME}/photo-backend.pid}"

if [[ ! -f "${PID_FILE}" ]]; then
  echo "未找到 PID 文件：${PID_FILE}"
  exit 0
fi

PID="$(cat "${PID_FILE}" 2>/dev/null || true)"
if [[ -z "${PID}" ]]; then
  echo "PID 文件为空，清理后退出。"
  rm -f "${PID_FILE}"
  exit 0
fi

if kill -0 "${PID}" >/dev/null 2>&1; then
  kill "${PID}"
  echo "已停止 photo-backend，PID=${PID}"
else
  echo "进程不存在，清理 PID 文件。"
fi

rm -f "${PID_FILE}"
