# Android 客户端 UI 现代化改进

## 概述
本次更新对照片应用 Android 客户端进行了全面的 UI 现代化改造，使用了最新的 Material 3 设计系统、Accompanist 扩展库以及 Jetpack Compose 最新特性。

## 主要改进

### 1. 主题系统 (Material You)
- 完整的 Material 3 动态颜色支持
- 适配系统深色/浅色模式
- 自定义渐变色和强调色
- 圆角形状系统

### 2. 开源 UI 库集成
```kotlin
// Accompanist 扩展库
com.google.accompanist:accompanist-systemuicontroller    // 系统栏控制
com.google.accompanist:accompanist-flowlayout            // 流式布局
com.google.accompanist:accompanist-placeholder-material3 // 占位符
com.google.accompanist:accompanist-swiperefresh          // 下拉刷新
```

### 3. 主屏幕现代化
- **顶部应用栏**: 带滚动隐藏效果的现代化 AppBar
- **设置面板**: 卡片式可折叠设置区域
- **统计信息**: Chip 风格的数据展示
- **分组选择**: InputChip 风格的分组模式切换
- **浮动按钮**: 扩展 FAB 用于快速刷新

### 4. 照片卡片组件
- **按压动画**: 缩放反馈效果
- **圆角卡片**: 16dp 大圆角设计
- **渐变遮罩**: 图片底部信息渐变
- **动态宽高比**: 根据照片 ID 模拟不同尺寸 (1:1, 3:4, 4:3, 9:16, 16:9, 2:3, 3:2)
- **瀑布流效果**: 不规则网格布局

### 5. 沉浸式图片查看器
- **全屏体验**: 隐藏系统栏的沉浸式浏览
- **手势操作**: 
  - 双击缩放 (100% → 250%)
  - 捏合缩放 (100% - 500%)
  - 左右滑动切换
- **动画过渡**: 
  - 顶部/底部栏滑入滑出
  - 缩放比例提示淡入淡出
- **页面指示**: 当前页码 / 总页数
- **照片信息**: 日期、文件大小显示

### 6. 动画效果
- 列表项动画 (`animateItemPlacement`)
- 展开/收起动画 (`AnimatedVisibility`)
- 状态切换动画 (`animateFloatAsState`)
- 卡片按压缩放

### 7. 交互细节
- 空状态提示（带操作按钮）
- 加载指示器（圆形进度）
- 底部加载提示
- 消息提示横幅
- 在线状态指示点

## 文件结构
```
android/app/src/main/java/com/example/photoapp/
├── MainActivity.kt                          # 应用入口（更新）
├── ui/
│   ├── PhotoViewModel.kt                    # 原 ViewModel
│   ├── PhotoScreen.kt                       # 原界面（保留兼容）
│   ├── theme/
│   │   ├── Color.kt                         # 颜色定义
│   │   ├── Theme.kt                         # 主题配置
│   │   └── Type.kt                          # 字体样式
│   ├── components/
│   │   ├── Components.kt                    # 通用组件
│   │   ├── PhotoCard.kt                     # 照片卡片
│   │   └── PhotoViewer.kt                   # 图片查看器
│   └── screens/
│       └── MainScreen.kt                    # 新主屏幕
```

## 使用说明
应用启动后自动应用新的现代化 UI：
1. 点击右上角设置图标展开/收起服务器配置
2. 选择分组模式（无/按天/按周/按月/按年）
3. 点击照片卡片全屏查看
4. 在查看器中双击缩放、滑动切换

## 技术栈
- **UI Framework**: Jetpack Compose + Material 3
- **Image Loading**: Coil
- **Extensions**: Accompanist
- **Theme**: Material You (动态颜色)
- **Minimum SDK**: 26 (Android 8.0)
- **Target SDK**: 34 (Android 14)
