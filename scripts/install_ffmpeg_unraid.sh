#!/usr/bin/env bash
set -euo pipefail

# Unraid 安装 ffmpeg 静态版到 appdata/bin
# 默认 x86_64，若是 aarch64 请改成对应下载地址
APP_HOME="${UNRAID_APP_DIR:-/mnt/user/appdata/photo-app}"
BIN_DIR="${BIN_DIR:-${APP_HOME}/bin}"
TMP_DIR="${TMP_DIR:-/tmp/photo-app-ffmpeg}"

FFMPEG_URL_X86_64="${FFMPEG_URL_X86_64:-https://johnvansickle.com/ffmpeg/releases/ffmpeg-release-amd64-static.tar.xz}"

ARCH="$(uname -m)"
if [[ "${ARCH}" != "x86_64" ]]; then
  echo "当前架构是 ${ARCH}，此脚本默认只处理 x86_64。"
  echo "请手动设置适配架构的下载地址后再执行。"
  echo "示例：FFMPEG_URL_X86_64=<你的地址> ./scripts/install_ffmpeg_unraid.sh"
  exit 1
fi

mkdir -p "${BIN_DIR}" "${TMP_DIR}"
cd "${TMP_DIR}"

ARCHIVE="ffmpeg-static.tar.xz"

echo "下载 ffmpeg 静态包..."
if command -v curl >/dev/null 2>&1; then
  curl -L "${FFMPEG_URL_X86_64}" -o "${ARCHIVE}"
elif command -v wget >/dev/null 2>&1; then
  wget -O "${ARCHIVE}" "${FFMPEG_URL_X86_64}"
else
  echo "系统缺少 curl/wget，请先安装其中一个。"
  exit 1
fi

echo "解压并安装..."
rm -rf ffmpeg-static-unpack
mkdir -p ffmpeg-static-unpack

tar -xf "${ARCHIVE}" -C ffmpeg-static-unpack

ROOT_DIR="$(find ffmpeg-static-unpack -mindepth 1 -maxdepth 1 -type d | head -n 1)"
if [[ -z "${ROOT_DIR}" ]]; then
  echo "未找到解压目录，安装失败。"
  exit 1
fi

if [[ ! -f "${ROOT_DIR}/ffmpeg" ]]; then
  echo "静态包内未找到 ffmpeg，可执行文件安装失败。"
  exit 1
fi

cp "${ROOT_DIR}/ffmpeg" "${BIN_DIR}/ffmpeg"
chmod +x "${BIN_DIR}/ffmpeg"

if [[ -f "${ROOT_DIR}/ffprobe" ]]; then
  cp "${ROOT_DIR}/ffprobe" "${BIN_DIR}/ffprobe"
  chmod +x "${BIN_DIR}/ffprobe"
fi

echo "安装完成：${BIN_DIR}/ffmpeg"
"${BIN_DIR}/ffmpeg" -version | head -n 1 || true
