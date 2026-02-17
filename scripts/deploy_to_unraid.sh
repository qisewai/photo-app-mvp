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
INSTALL_VIPS_SCRIPT="${PROJECT_ROOT}/scripts/install_vips_unraid.sh"
LOCAL_VIPS_ARCHIVE="${LOCAL_VIPS_ARCHIVE:-${PROJECT_ROOT}/scripts/vips-8.18.0.tar.xz}"
REMOTE_VIPS_ARCHIVE="${UNRAID_APP_DIR}/scripts/$(basename "${LOCAL_VIPS_ARCHIVE}")"
# 设为 1 时，部署后自动在 Unraid 端执行 vips 安装。
INSTALL_VIPS_ON_DEPLOY="${INSTALL_VIPS_ON_DEPLOY:-1}"

# 仅允许“预编译二进制包”，要求压缩包内包含 bin/vipsthumbnail。
archive_has_vipsthumbnail_bin() {
  local archive="$1"
  case "${archive}" in
    *.tar.gz|*.tgz|*.tar.xz|*.txz)
      tar -tf "${archive}" | grep -Eq '(^|/)bin/vipsthumbnail$'
      ;;
    *.zip)
      unzip -l "${archive}" | grep -Eq '(^|/)bin/vipsthumbnail$'
      ;;
    *)
      return 1
      ;;
  esac
}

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
scp "${INSTALL_VIPS_SCRIPT}" "${UNRAID_USER}@${UNRAID_HOST}:${UNRAID_APP_DIR}/scripts/install_vips_unraid.sh"

VIPS_ARCHIVE_VALID=0
if [[ -f "${LOCAL_VIPS_ARCHIVE}" ]]; then
  if archive_has_vipsthumbnail_bin "${LOCAL_VIPS_ARCHIVE}"; then
    VIPS_ARCHIVE_VALID=1
    echo "上传 vips 预编译包：${LOCAL_VIPS_ARCHIVE}"
    scp "${LOCAL_VIPS_ARCHIVE}" "${UNRAID_USER}@${UNRAID_HOST}:${REMOTE_VIPS_ARCHIVE}"
  else
    echo "检测到 ${LOCAL_VIPS_ARCHIVE} 不包含 bin/vipsthumbnail，疑似源码包。"
    echo "已跳过上传与自动安装，请替换为预编译二进制包后重试。"
  fi
else
  echo "未找到 vips 预编译包：${LOCAL_VIPS_ARCHIVE}（跳过上传）"
fi

ssh "${UNRAID_USER}@${UNRAID_HOST}" "chmod +x '${UNRAID_APP_DIR}/bin/photo-backend' '${UNRAID_APP_DIR}/scripts/unraid_start.sh' '${UNRAID_APP_DIR}/scripts/unraid_stop.sh' '${UNRAID_APP_DIR}/scripts/install_ffmpeg_unraid.sh' '${UNRAID_APP_DIR}/scripts/install_vips_unraid.sh'"

if [[ "${INSTALL_VIPS_ON_DEPLOY}" == "1" ]] && [[ "${VIPS_ARCHIVE_VALID}" == "1" ]]; then
  echo "在 Unraid 上安装 vipsthumbnail ..."
  ssh "${UNRAID_USER}@${UNRAID_HOST}" "UNRAID_APP_DIR='${UNRAID_APP_DIR}' VIPS_BIN_FILE='${REMOTE_VIPS_ARCHIVE}' '${UNRAID_APP_DIR}/scripts/install_vips_unraid.sh'"
fi

echo "上传完成：${UNRAID_USER}@${UNRAID_HOST}:${UNRAID_APP_DIR}/bin/photo-backend"
