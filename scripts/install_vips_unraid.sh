#!/usr/bin/env bash
set -euo pipefail

# Unraid 安装 vipsthumbnail：
# 1) 若设置 VIPS_BIN_FILE / VIPS_BIN_URL，优先从预编译包安装真实 vipsthumbnail
# 2) 否则自动安装 pyvips-binary，并生成兼容的 vipsthumbnail 包装命令
APP_HOME="${UNRAID_APP_DIR:-/mnt/user/appdata/photo-app}"
BIN_DIR="${BIN_DIR:-${APP_HOME}/bin}"
TMP_DIR="${TMP_DIR:-/tmp/photo-app-vips}"
VENV_DIR="${VENV_DIR:-${APP_HOME}/pyvips-venv}"
PYTHON_BIN="${PYTHON_BIN:-python3}"
VIPS_BIN_URL="${VIPS_BIN_URL:-}"
VIPS_BIN_FILE="${VIPS_BIN_FILE:-}"
PIP_INDEX_URL="${PIP_INDEX_URL:-}"

download_file() {
  local url="$1"
  local output="$2"
  if command -v curl >/dev/null 2>&1; then
    curl -fL "${url}" -o "${output}"
  elif command -v wget >/dev/null 2>&1; then
    wget -O "${output}" "${url}"
  else
    echo "系统缺少 curl/wget，请先安装其中一个。"
    exit 1
  fi
}

install_from_archive() {
  local archive="$1"
  local unpack_dir="${TMP_DIR}/unpack"
  rm -rf "${unpack_dir}"
  mkdir -p "${unpack_dir}"

  case "${archive}" in
    *.tar.gz|*.tgz)
      tar -xzf "${archive}" -C "${unpack_dir}"
      ;;
    *.tar.xz|*.txz)
      tar -xJf "${archive}" -C "${unpack_dir}"
      ;;
    *.zip)
      if ! command -v unzip >/dev/null 2>&1; then
        echo "安装包为 zip，但系统没有 unzip，请先安装 unzip。"
        exit 1
      fi
      unzip -q "${archive}" -d "${unpack_dir}"
      ;;
    *)
      echo "不支持的压缩格式：${archive}"
      echo "请提供 .tar.gz / .tar.xz / .zip"
      exit 1
      ;;
  esac

  local vips_bin_path
  vips_bin_path="$(find "${unpack_dir}" -type f -name vipsthumbnail | head -n 1 || true)"
  if [[ -z "${vips_bin_path}" ]]; then
    echo "安装包中未找到可执行文件 vipsthumbnail。"
    echo "请确认这是预编译二进制包，而不是源码包。"
    exit 1
  fi
  chmod +x "${vips_bin_path}" || true

  # 常见目录结构：<root>/bin/vipsthumbnail + <root>/lib/*
  if [[ "${vips_bin_path}" == */bin/vipsthumbnail ]]; then
    local dist_root="${vips_bin_path%/bin/vipsthumbnail}"
    local target_dist="${APP_HOME}/vips-dist"
    rm -rf "${target_dist}"
    mkdir -p "${target_dist}"
    cp -a "${dist_root}/." "${target_dist}/"
    cat > "${BIN_DIR}/vipsthumbnail" <<EOF
#!/usr/bin/env bash
set -euo pipefail
DIST_DIR="${target_dist}"
export LD_LIBRARY_PATH="\${DIST_DIR}/lib:\${LD_LIBRARY_PATH:-}"
exec "\${DIST_DIR}/bin/vipsthumbnail" "\$@"
EOF
    chmod +x "${BIN_DIR}/vipsthumbnail"
  else
    local target_bin="${APP_HOME}/vips-bin"
    rm -rf "${target_bin}"
    mkdir -p "${target_bin}"
    cp -a "${vips_bin_path}" "${target_bin}/vipsthumbnail"
    chmod +x "${target_bin}/vipsthumbnail"
    ln -sf "${target_bin}/vipsthumbnail" "${BIN_DIR}/vipsthumbnail"
  fi
}

install_pyvips_wrapper() {
  if ! command -v "${PYTHON_BIN}" >/dev/null 2>&1; then
    echo "未找到 ${PYTHON_BIN}，无法安装 pyvips 包装版。"
    echo "可改用预编译包方式：VIPS_BIN_URL=<下载地址> ./scripts/install_vips_unraid.sh"
    exit 1
  fi

  mkdir -p "${APP_HOME}"
  if [[ ! -x "${VENV_DIR}/bin/python3" ]]; then
    echo "创建 Python 虚拟环境：${VENV_DIR}"
    "${PYTHON_BIN}" -m venv "${VENV_DIR}"
  fi

  local pip_cmd="${VENV_DIR}/bin/pip"
  echo "安装 pyvips-binary ..."
  if [[ -n "${PIP_INDEX_URL}" ]]; then
    "${pip_cmd}" install -i "${PIP_INDEX_URL}" --upgrade pip >/dev/null
    "${pip_cmd}" install -i "${PIP_INDEX_URL}" --upgrade "pyvips>=2.2.3" "pyvips-binary>=8.18.0" >/dev/null
  else
    "${pip_cmd}" install --upgrade pip >/dev/null
    "${pip_cmd}" install --upgrade "pyvips>=2.2.3" "pyvips-binary>=8.18.0" >/dev/null
  fi

  cat > "${BIN_DIR}/vipsthumbnail" <<EOF
#!/usr/bin/env bash
set -euo pipefail
PY_BIN="${VENV_DIR}/bin/python3"
if [[ ! -x "\${PY_BIN}" ]]; then
  echo "未找到 pyvips 运行环境：\${PY_BIN}"
  exit 1
fi

exec "\${PY_BIN}" - "\$@" <<'PY'
import os
import re
import sys

def parse_output(raw: str):
    match = re.match(r"^(.*?)(\\[[^\\]]*\\])?$", raw)
    if not match:
        return raw, 88
    path = match.group(1)
    opts = match.group(2) or ""
    quality = 88
    q_match = re.search(r"Q=(\\d+)", opts, re.IGNORECASE)
    if q_match:
        quality = max(1, min(100, int(q_match.group(1))))
    return path, quality

def parse_edge(size_text: str):
    if "x" in size_text:
        left, right = size_text.split("x", 1)
        a = int(left or "0")
        b = int(right or "0")
        value = max(a, b)
    else:
        value = int(size_text)
    return max(1, value)

def print_help():
    print("用法: vipsthumbnail <输入文件> --size 512x512 -o 输出.jpg[Q=88]")

def main(argv):
    if "--version" in argv:
        try:
            import pyvips  # type: ignore
            print(f"vipsthumbnail (pyvips-wrapper) pyvips={pyvips.__version__}")
        except Exception:
            print("vipsthumbnail (pyvips-wrapper)")
        return 0

    if "--help" in argv or "-h" in argv:
        print_help()
        return 0

    source = None
    size_text = "512x512"
    output = None

    i = 0
    while i < len(argv):
        arg = argv[i]
        if arg in ("--size", "-s"):
            i += 1
            if i >= len(argv):
                print("缺少 --size 参数值", file=sys.stderr)
                return 2
            size_text = argv[i]
        elif arg in ("-o", "--output"):
            i += 1
            if i >= len(argv):
                print("缺少 -o 参数值", file=sys.stderr)
                return 2
            output = argv[i]
        elif arg.startswith("-"):
            # 兼容更多参数时可在这里扩展
            pass
        elif source is None:
            source = arg
        i += 1

    if not source or not output:
        print_help()
        return 2

    edge = parse_edge(size_text)
    out_path, quality = parse_output(output)
    out_dir = os.path.dirname(out_path)
    if out_dir:
        os.makedirs(out_dir, exist_ok=True)

    try:
        import pyvips  # type: ignore
        image = pyvips.Image.thumbnail(source, edge, height=edge, size="down")
        image.write_to_file(f"{out_path}[Q={quality}]")
        return 0
    except Exception as exc:
        print(f"pyvips 生成缩略图失败: {exc}", file=sys.stderr)
        return 1

if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
PY
EOF
  chmod +x "${BIN_DIR}/vipsthumbnail"
}

mkdir -p "${BIN_DIR}" "${TMP_DIR}"

if [[ -n "${VIPS_BIN_FILE}" ]]; then
  if [[ ! -f "${VIPS_BIN_FILE}" ]]; then
    echo "指定的 VIPS_BIN_FILE 不存在：${VIPS_BIN_FILE}"
    exit 1
  fi
  echo "从本地文件安装 vipsthumbnail ..."
  install_from_archive "${VIPS_BIN_FILE}"
elif [[ -n "${VIPS_BIN_URL}" ]]; then
  echo "从预编译包安装 vipsthumbnail ..."
  ARCHIVE_PATH="${TMP_DIR}/vips-package"
  case "${VIPS_BIN_URL}" in
    *.tar.gz|*.tgz) ARCHIVE_PATH="${ARCHIVE_PATH}.tar.gz" ;;
    *.tar.xz|*.txz) ARCHIVE_PATH="${ARCHIVE_PATH}.tar.xz" ;;
    *.zip) ARCHIVE_PATH="${ARCHIVE_PATH}.zip" ;;
    *) ARCHIVE_PATH="${ARCHIVE_PATH}.tar.gz" ;;
  esac
  download_file "${VIPS_BIN_URL}" "${ARCHIVE_PATH}"
  install_from_archive "${ARCHIVE_PATH}"
else
  echo "未设置 VIPS_BIN_URL，改用 pyvips 包装版安装 vipsthumbnail ..."
  install_pyvips_wrapper
fi

echo "安装完成：${BIN_DIR}/vipsthumbnail"
"${BIN_DIR}/vipsthumbnail" --version || true
