# Photo App MVP

全栈照片管理系统，支持目录扫描、EXIF/GPS 元数据提取、多平台浏览与管理。

## 技术栈

| 模块 | 技术 |
|------|------|
| 后端 | Rust · Axum · SQLite (Rusqlite) · Argon2 · libvips |
| Web 管理端 | React 18 · TypeScript · Vite · Ant Design 5 · MapLibre GL |
| Android 客户端 | Kotlin · Jetpack Compose · Material 3 · Coil · ExoPlayer |
| 部署 | Docker · Docker Compose · Unraid 脚本 |

## 功能概览

- **照片管理** — 目录扫描、媒体索引、EXIF/GPS 元数据提取
- **照片墙浏览** — 无限滚动、按天/周/月/年分组、全屏沉浸式查看
- **标签系统** — 手动标签 + 基于地理位置的自动标签、标签搜索
- **地图浏览** — 基于 GPS 坐标的点位聚合与地图浏览
- **视频播放** — 内置播放器，支持视频缩略图与元信息查看
- **用户管理** — 管理员/公开角色、登录认证、会话管理
- **预览引擎** — 智能缩略图缓存，支持 HEIC/HEIF 格式
- **手机备份** — Android 端后台自动备份上传
- **多平台** — Web 管理端、Android 客户端，共享 REST API

## 目录结构

```text
photo-app-mvp/
├── backend/              # Rust 后端（含内嵌 Web 管理端）
│   ├── src/main.rs       # 服务端实现
│   ├── Cargo.toml
│   └── web_dist/         # 内嵌的 React 构建产物
├── web-admin/            # React 管理前端
│   ├── src/
│   │   ├── pages/        # 登录、图库、地图、设置、用户管理、系统信息
│   │   ├── components/   # PhotoCard、PhotoViewer、PhotoWall 等
│   │   ├── api/          # API 客户端
│   │   └── types.ts      # 类型定义
│   └── package.json
├── android/              # Android 客户端
│   └── app/src/main/java/com/example/photoapp/
│       ├── data/         # API、Model、本地存储、Repository
│       └── ui/           # Screen、Component、ViewModel
├── scripts/              # 构建与部署脚本
├── docker-compose.yml
├── Dockerfile
└── README.md
```

## 快速开始

### 1. 启动 Rust 后端（本地）

```bash
cd backend
mkdir -p ./data
cargo run
```

可选环境变量：

| 变量 | 默认值 | 说明 |
|------|--------|------|
| `PHOTO_BIND_ADDR` | `0.0.0.0:8080` | 监听地址 |
| `PHOTO_DB_PATH` | `./photo.db` | 数据库路径 |
| `PHOTO_ROOT_DIR` | `./data` | 默认扫描目录 |
| `PHOTO_PREVIEW_CACHE_DIR` | `./preview_cache` | 预览图缓存目录 |
| `PHOTO_ADMIN_USER` | `admin` | 管理后台用户名 |
| `PHOTO_ADMIN_PASS` | `admin123` | 管理后台密码 |

常用接口：

- `GET /health` — 健康检查
- `POST /api/v1/scan` — 触发扫描，请求体：`{"root_path":"/home/ning/图片"}`
- `GET /api/v1/media?page=1&page_size=30` — 分页查询媒体
- `GET /api/v1/raw?path=/absolute/path/to/image.jpg` — 获取原图
- `GET /api/v1/admin/preview?path=...&token=...` — 缩略图/预览图
- `GET /api/v1/admin/media-map?min_lng=...&min_lat=...&max_lng=...&max_lat=...` — 地图点位查询

本机一键调试（前后端同时启动）：

```bash
./scripts/dev_local.sh
```

### 2. Web 管理端开发模式

```bash
cd web-admin
npm install
npm run dev
```

- 开发地址：`http://127.0.0.1:5173`
- 已配置 `/api` 代理到 `http://127.0.0.1:8080`
- 功能：登录、扫描目录、图片墙、自动分页、时间分组、地图点位聚合、全屏浏览（缩放/翻页）

### 3. Web 管理端（嵌入 Rust 可执行程序）

构建脚本会先构建 `web-admin`，再把产物拷贝到 `backend/web_dist`，最后编译 Rust 后端，最终为单可执行文件部署。

访问地址：`http://127.0.0.1:8080/admin`

预览引擎说明：
- 后端优先使用 `vipsthumbnail`（libvips）生成预览图
- 若不可用，预览接口返回错误
- 缩略图按需生成并缓存到 `PHOTO_PREVIEW_CACHE_DIR`

### 4. 构建与部署到 Unraid

本地构建：

```bash
./scripts/build_backend_unraid.sh
```

前端构建相关环境变量（可选）：
- `PHOTO_FORCE_WEB_INSTALL=1` — 强制重新安装前端依赖
- `PHOTO_SKIP_WEB_INSTALL=1` — 跳过前端依赖安装
- `PHOTO_NPM_REGISTRY=https://registry.npmjs.org` — 临时指定 npm 源

构建产物：`dist/photo-backend-linux-x86_64`

部署到 Unraid：

```bash
UNRAID_HOST=192.168.1.10 UNRAID_USER=root ./scripts/deploy_to_unraid.sh
```

在 Unraid 上安装预览工具（vips）：

```bash
cd /mnt/user/appdata/photo-app
./scripts/install_vips_unraid.sh
```

启动/停止服务：

```bash
# 启动
cd /mnt/user/appdata/photo-app
PHOTO_ROOT_DIR=/mnt/user/你的照片目录 \
PHOTO_ADMIN_PASS='你的强密码' \
./scripts/unraid_start.sh

# 停止
./scripts/unraid_stop.sh
```

### 5. Android 客户端

1. 使用 Android Studio 打开 `android/` 目录
2. 等待 Gradle 同步完成
3. 运行 App

功能：
- 照片墙网格浏览，下滑自动分页
- 时间分组：不分组 / 按天 / 按周 / 按月 / 按年
- 全屏沉浸式浏览，支持缩放、双击、下滑关闭、共享元素动画
- 视频播放（ExoPlayer）
- 标签搜索
- 后台自动备份上传
- 页面内可修改服务器地址

默认后端地址：`http://10.0.2.2:8080/`（模拟器访问宿主机），真机请在 App 内修改为局域网 IP。

### 6. Docker Compose 部署

```bash
docker compose up -d --build
```

- 管理页：`http://<IP>:8080/admin`
- 默认照片目录：`/mnt/user/photos`（可在 `docker-compose.yml` 中修改）
- 首次使用请修改 `PHOTO_ADMIN_PASS` 和 `PHOTO_PUBLIC_PASS`

### 7. 一键构建并部署到 Unraid（推荐）

无需 Docker Hub，本地构建后直接部署：

```bash
UNRAID_HOST=192.168.1.10 \
UNRAID_USER=root \
UNRAID_APP_DIR=/mnt/user/appdata/photo-app \
UNRAID_PHOTO_DIR=/mnt/user/photos \
PHOTO_ADMIN_PASS='你的强密码' \
PHOTO_PUBLIC_PASS='你的强密码' \
./scripts/deploy_docker_unraid.sh
```

可选参数：
- `IMAGE_NAME` / `IMAGE_TAG` — 镜像名与标签（默认 `photo-app-mvp:unraid`）
- `PHOTO_APP_PORT` — 对外端口（默认 `8080`）
- `KEEP_LOCAL_ARCHIVE=0` — 部署后删除本地 tar 包
- `KEEP_REMOTE_ARCHIVE=1` — 保留 Unraid 上的 tar 包

仅更新 compose 配置（不重新构建镜像）：

```bash
UNRAID_HOST=192.168.1.10 ./scripts/update_compose_unraid.sh
```
