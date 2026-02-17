# Android 客户端更新说明

## 概述
本次更新对 Android 客户端进行了全面重构，以适配后端和 Web 端的完整功能，同时保持现代化的 UI 设计。

## 主要更新内容

### 1. 完整的 API 接口层 (`data/api/`)

#### 公共 API
- `GET /health` - 健康检查
- `POST /api/v1/scan` - 扫描照片（公共用户）
- `GET /api/v1/photos` - 列出照片（公共用户）
- `GET /api/v1/raw` - 获取原图

#### 管理员 API
- `POST /api/v1/admin/login` - 管理员登录
- `GET /api/v1/admin/me` - 获取当前用户信息
- `GET /api/v1/admin/heic-tools` - HEIC 工具状态
- `GET /api/v1/admin/system-info` - 系统信息
- `POST /api/v1/admin/scan` - 开始扫描任务
- `GET /api/v1/admin/scan-jobs` - 列出扫描任务
- `POST /api/v1/admin/scan-jobs/:id/stop` - 停止扫描任务
- `GET /api/v1/admin/photos` - 列出照片（管理员）
- `GET /api/v1/admin/photos-map` - 地图照片点位
- `GET /api/v1/admin/preview` - 获取预览图
- `GET/POST /api/v1/admin/roots` - 扫描目录管理
- `GET/PUT /api/v1/admin/scan-settings` - 扫描设置
- `GET/POST /api/v1/admin/users` - 用户管理

### 2. 数据模型 (`data/model/`)
- 完整的数据类定义，与后端 API 一一对应
- 使用 Gson 注解处理蛇形命名法
- 包含所有请求/响应模型

### 3. 数据存储 (`data/local/`)
- **AuthDataStore**: 使用 Jetpack DataStore 保存用户认证信息
- Token 持久化
- 用户信息缓存
- 服务器 URL 存储

### 4. Repository 层 (`data/repository/`)
- 统一的错误处理（ApiException 密封类）
- Result 包装类处理成功/失败状态
- 协程支持，自动线程切换

### 5. 全新界面

#### 登录界面 (`screens/LoginScreen.kt`)
- 现代化的登录表单
- 用户名/密码输入
- 加载状态指示
- 错误提示（Snackbar）

#### 主界面 (`screens/MainScreen.kt`)
- 未登录时显示登录提示
- 登录后显示用户相关功能入口
- 保持原有的照片浏览功能

#### 扫描任务管理 (`screens/ScanJobsScreen.kt`)
- 任务列表展示
- 实时状态更新（排队中/运行中/已完成/失败/已停止）
- 任务统计信息（已扫描/图片/新增/更新）
- 停止任务功能
- 新建扫描任务

#### 设置界面 (`screens/SettingsScreen.kt`)
- 用户信息卡片
- 扫描目录管理（添加/删除）
- 自动扫描设置（开关、间隔、下次扫描时间）
- 退出登录

### 6. ViewModel 更新
- 集成管理员功能
- 扫描任务管理
- 目录管理
- 用户认证状态管理

## 文件结构
```
android/app/src/main/java/com/example/photoapp/
├── MainActivity.kt
├── data/
│   ├── api/
│   │   ├── ApiConfig.kt          # API 配置管理
│   │   └── PhotoApi.kt           # Retrofit API 接口
│   ├── local/
│   │   └── AuthDataStore.kt      # 认证数据存储
│   ├── model/
│   │   └── Models.kt             # 数据模型
│   └── repository/
│       └── PhotoRepository.kt    # 数据仓库
└── ui/
    ├── PhotoViewModel.kt         # 更新后的 ViewModel
    ├── components/               # UI 组件
    ├── screens/                  # 界面
    │   ├── LoginScreen.kt        # 登录
    │   ├── MainScreen.kt         # 主界面
    │   ├── ScanJobsScreen.kt     # 扫描任务
    │   └── SettingsScreen.kt     # 设置
    └── theme/                    # 主题
```

## 技术栈更新
- **网络**: Retrofit + OkHttp + Gson
- **数据存储**: Jetpack DataStore
- **图片加载**: Coil
- **UI**: Jetpack Compose + Material 3
- **异步**: Kotlin Coroutines

## 使用说明

### 未登录状态
1. 可以浏览公共照片（如果后端配置了公共用户）
2. 可以设置服务器地址
3. 显示登录提示，点击可跳转到登录界面

### 登录后
1. 点击右上角菜单进入设置
2. 在设置中管理扫描目录
3. 配置自动扫描
4. 点击右上角时钟图标管理扫描任务
5. 可以执行手动扫描

## 构建
```bash
cd android
./gradlew :app:assembleDebug
```

APK 输出路径: `app/build/outputs/apk/debug/app-debug.apk`
