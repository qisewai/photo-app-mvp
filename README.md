# photo-app-mvp

最小实现工程，包含：
- `backend/` Rust 后端（目录扫描 + SQLite 入库 + 照片接口 + 内嵌 Web 管理端）
- `web-admin/` React + Vite + TypeScript + Ant Design 管理前端
- `android/` Android 前端（Compose 页面，支持扫描与浏览）

## 目录结构

```text
photo-app-mvp/
  backend/
  web-admin/
  android/
  scripts/
```

## 1. 启动 Rust 后端（本地）

```bash
cd backend
mkdir -p ./data
cargo run
```

可选环境变量：

- `PHOTO_BIND_ADDR`：监听地址，默认 `0.0.0.0:8080`
- `PHOTO_DB_PATH`：数据库路径，默认 `./photo.db`
- `PHOTO_ROOT_DIR`：默认扫描目录，默认 `./data`
- `PHOTO_PREVIEW_CACHE_DIR`：HEIC 预览缓存目录，默认 `./preview_cache`
- `PHOTO_ADMIN_USER`：管理后台用户名，默认 `admin`
- `PHOTO_ADMIN_PASS`：管理后台密码，默认 `admin123`

常用接口：

- `GET /health`
- `POST /api/v1/scan`，请求体示例：`{"root_path":"/home/ning/图片"}`
- `GET /api/v1/photos?page=1&page_size=30`
- `GET /api/v1/raw?path=/absolute/path/to/image.jpg`
- `GET /api/v1/admin/preview?path=/absolute/path/to/image.heic&token=...`（HEIC 优先转 JPEG 预览）
- `GET /api/v1/admin/heic-tools`（查看服务端可用 HEIC 转码工具）

## 2. Web 管理端开发模式

```bash
cd web-admin
npm install
npm run dev
```

说明：
- 开发地址：`http://127.0.0.1:5173`
- 已配置 `/api` 代理到 `http://127.0.0.1:8080`
- 功能包含：登录、扫描目录、图片墙、下滑自动加载、按天/周/月/年分组、弹层浏览（上一张/下一张/缩放）

## 3. Web 管理端（嵌入 Rust 可执行程序）

构建脚本会先构建 `web-admin`，再把产物拷贝到 `backend/web_dist`，最后编译 Rust 后端。最终仍为单可执行文件部署。

访问地址：
- `http://127.0.0.1:8080/admin`
- `http://127.0.0.1:8080/`（会跳转到管理页路由）

HEIC 预览说明：
- 后端会依次尝试 `magick`、`convert`、`ffmpeg`、`heif-convert`、`vipsthumbnail` 转码
- 若系统未安装这些工具，则 HEIC 在 Web 中可能无法预览，但可下载原图

## 4. 生成与部署可执行文件（Unraid）

先在本地构建可执行文件：

```bash
cd /home/ning/photo-app-mvp
./scripts/build_backend_unraid.sh
```

前端依赖安装相关环境变量（可选）：
- `PHOTO_FORCE_WEB_INSTALL=1`：强制重新安装 `web-admin/node_modules`
- `PHOTO_SKIP_WEB_INSTALL=1`：跳过前端依赖安装（已安装依赖时可加速）
- `PHOTO_NPM_REGISTRY=https://registry.npmjs.org`：临时指定 npm 源

构建产物：

- `dist/photo-backend-linux-x86_64`

部署到 Unraid：

```bash
cd /home/ning/photo-app-mvp
UNRAID_HOST=192.168.1.10 UNRAID_USER=root ./scripts/deploy_to_unraid.sh
```

在 Unraid 安装 HEIC 转码工具（推荐先装 ffmpeg）：

```bash
cd /mnt/user/appdata/photo-app
/mnt/user/appdata/photo-app/scripts/install_ffmpeg_unraid.sh
```

说明：
- `unraid_start.sh` 已自动把 `/mnt/user/appdata/photo-app/bin` 加入 `PATH`
- 安装后重启后端即可被管理页检测到

在 Unraid 上启动服务：

```bash
cd /mnt/user/appdata/photo-app
PHOTO_ROOT_DIR=/mnt/user/你的照片目录 \
PHOTO_ADMIN_USER=admin \
PHOTO_ADMIN_PASS='你的强密码' \
/mnt/user/appdata/photo-app/scripts/unraid_start.sh
```

停止服务：

```bash
/mnt/user/appdata/photo-app/scripts/unraid_stop.sh
```

## 5. 运行 Android 前端

1. 使用 Android Studio 打开 `android/`。
2. 等待 Gradle 同步完成。
3. 启动模拟器后运行 App。

Android 端当前能力：
- 照片墙网格浏览，支持下滑自动分页加载
- 支持时间分组：不分组 / 按天 / 按周 / 按月 / 按年
- 点击照片进入全屏浏览，支持上一张/下一张、缩放、双击重置
- 页面内可直接修改后端服务器地址和端口（支持输入 `10.0.2.2:8080` 或完整 `http://ip:port`）

默认后端地址写死为：`http://10.0.2.2:8080/`（模拟器访问宿主机）。
如果使用真机，请把 `android/app/src/main/java/com/example/photoapp/data/ApiConfig.kt` 中地址改成宿主机局域网 IP。
