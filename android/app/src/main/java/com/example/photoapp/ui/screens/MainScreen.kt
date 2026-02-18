package com.example.photoapp.ui.screens

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.google.accompanist.swiperefresh.SwipeRefresh
import com.google.accompanist.swiperefresh.SwipeRefreshIndicator
import com.google.accompanist.swiperefresh.rememberSwipeRefreshState
import com.example.photoapp.data.api.ApiConfig
import com.example.photoapp.data.model.SyncStatus
import com.example.photoapp.data.model.UnifiedPhotoItem
import com.example.photoapp.ui.GroupMode
import com.example.photoapp.ui.PhotoViewModel
import com.example.photoapp.ui.components.ActionButton
import com.example.photoapp.ui.components.EmptyState
import com.example.photoapp.ui.components.ImmersivePhotoViewer
import com.example.photoapp.ui.components.LoadingIndicator
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale

private val GalleryBackground = Color(0xFF0B1118)
private val SegmentedBackground = Color(0xCC151F2C)
private val SegmentSelected = Color(0xFF2D3A4C)
private val SegmentText = Color(0xFFD7DEE9)
private val PullRefreshTriggerDistance = 36.dp

/**
 * 主界面导航
 */
@Composable
fun PhotoApp(
    viewModel: PhotoViewModel = viewModel()
) {
    val uiState = viewModel.uiState
    val context = LocalContext.current
    // 应用级返回动作：直接结束 Activity。
    val finishApp: () -> Unit = remember(context) {
        { (context as? Activity)?.finish() }
    }
    // 记录上一次返回按键时间戳，用于“再按一次返回退出”。
    var lastBackPressedAt by remember { mutableLongStateOf(0L) }

    val requestExit: () -> Unit = {
        val now = System.currentTimeMillis()
        if (now - lastBackPressedAt <= 1500L) {
            finishApp()
        } else {
            lastBackPressedAt = now
            Toast.makeText(context, "再按一次返回退出", Toast.LENGTH_SHORT).show()
        }
    }

    if (!uiState.authInitialized) {
        BackHandler {
            requestExit()
        }
        StartupLoadingScreen()
        return
    }

    if (uiState.isLoggedIn) {
        ModernPhotoScreen(
            viewModel = viewModel,
            onBack = requestExit
        )
    } else {
        BackHandler {
            requestExit()
        }
        LoginScreen(
            viewModel = viewModel,
            // 登录成功后状态会自动切换到主界面，无需手动导航。
            onLoginSuccess = {}
        )
    }
}

private enum class BottomTab {
    Gallery,
    Search,
    Favorites,
    Settings
}

/**
 * 主页面（底部 tab 内部切换）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ModernPhotoScreen(
    viewModel: PhotoViewModel = viewModel(),
    onBack: () -> Unit
) {
    val state = viewModel.uiState
    if (!state.isLoggedIn) return

    val gridState = rememberLazyGridState()
    var viewerPhotoId by rememberSaveable { mutableStateOf<String?>(null) }
    var bottomTab by rememberSaveable { mutableStateOf(BottomTab.Gallery) }

    val wallEntries = remember(state.galleryPhotos, state.groupMode) {
        buildWallEntries(state.galleryPhotos, state.groupMode)
    }

    // 切到非图库 tab 时关闭大图查看器，避免返回层级混乱。
    LaunchedEffect(bottomTab) {
        if (bottomTab != BottomTab.Gallery) {
            viewerPhotoId = null
        }
    }

    BackHandler {
        when {
            viewerPhotoId != null -> viewerPhotoId = null
            bottomTab != BottomTab.Gallery -> bottomTab = BottomTab.Gallery
            else -> onBack()
        }
    }

    Scaffold(
        topBar = {
            GalleryTopBar(
                currentTab = bottomTab,
                onOpenSettings = { bottomTab = BottomTab.Settings }
            )
        },
        bottomBar = {
            GalleryBottomNav(
                selectedTab = bottomTab,
                onSelect = { selected -> bottomTab = selected }
            )
        }
    ) { paddingValues ->
        when (bottomTab) {
            BottomTab.Gallery -> {
                InfinitePagingEffect(
                    gridState = gridState,
                    entrySize = wallEntries.size,
                    loading = state.loading,
                    loadingMore = state.loadingMore,
                    hasMore = state.hasMore,
                    onLoadMore = { viewModel.loadNextPage() }
                )

                GalleryTabContent(
                    state = state,
                    entries = wallEntries,
                    gridState = gridState,
                    paddingValues = paddingValues,
                    onPhotoClick = { photoUid -> viewerPhotoId = photoUid },
                    onGroupModeChange = { mode -> viewModel.changeGroupMode(mode) },
                    onScanDefault = { viewModel.scanDefaultDir() },
                    onPullRefresh = { viewModel.refresh(isPullRefresh = true) }
                )
            }

            BottomTab.Search -> {
                FeaturePlaceholder(
                    text = "搜索页开发中",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                )
            }

            BottomTab.Favorites -> {
                FeaturePlaceholder(
                    text = "收藏功能开发中",
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                )
            }

            BottomTab.Settings -> {
                SettingsContent(
                    viewModel = viewModel,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    onLogout = {
                        viewModel.logout()
                    }
                )
            }
        }
    }

    if (viewerPhotoId != null && bottomTab == BottomTab.Gallery) {
        val startIndex = state.galleryPhotos.indexOfFirst { it.uid == viewerPhotoId }.coerceAtLeast(0)
        ImmersivePhotoViewer(
            photos = state.galleryPhotos,
            startIndex = startIndex,
            onDismiss = { viewerPhotoId = null },
            adminToken = state.authToken
        )
    }
}

/**
 * 启动阶段加载页：等待本地登录态恢复完成。
 */
@Composable
private fun StartupLoadingScreen() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalleryTopBar(
    currentTab: BottomTab,
    onOpenSettings: () -> Unit
) {
    val title = when (currentTab) {
        BottomTab.Gallery -> "图库"
        BottomTab.Search -> "搜索"
        BottomTab.Favorites -> "收藏"
        BottomTab.Settings -> "设置"
    }

    TopAppBar(
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.SemiBold
            )
        },
        actions = {
            if (currentTab == BottomTab.Gallery) {
                IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Default.Settings, contentDescription = "设置")
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surface
        )
    )
}

@Composable
private fun GalleryBottomNav(
    selectedTab: BottomTab,
    onSelect: (BottomTab) -> Unit
) {
    NavigationBar(
        modifier = Modifier.navigationBarsPadding()
    ) {
        NavigationBarItem(
            selected = selectedTab == BottomTab.Gallery,
            onClick = { onSelect(BottomTab.Gallery) },
            icon = { Icon(Icons.Default.Folder, contentDescription = "图库") },
            label = { Text("图库") }
        )
        NavigationBarItem(
            selected = selectedTab == BottomTab.Search,
            onClick = { onSelect(BottomTab.Search) },
            icon = { Icon(Icons.Default.Search, contentDescription = "搜索") },
            label = { Text("搜索") }
        )
        NavigationBarItem(
            selected = selectedTab == BottomTab.Favorites,
            onClick = { onSelect(BottomTab.Favorites) },
            icon = { Icon(Icons.Default.Favorite, contentDescription = "收藏") },
            label = { Text("收藏") }
        )
        NavigationBarItem(
            selected = selectedTab == BottomTab.Settings,
            onClick = { onSelect(BottomTab.Settings) },
            icon = { Icon(Icons.Default.Settings, contentDescription = "设置") },
            label = { Text("设置") }
        )
    }
}

@Composable
private fun GalleryTabContent(
    state: com.example.photoapp.ui.PhotoUiState,
    entries: List<WallEntry>,
    gridState: LazyGridState,
    paddingValues: PaddingValues,
    onPhotoClick: (String) -> Unit,
    onGroupModeChange: (GroupMode) -> Unit,
    onScanDefault: () -> Unit,
    onPullRefresh: () -> Unit
) {
    // 图库主体状态：用于空态/加载态/内容态的平滑过渡。
    val contentState = when {
        state.loading && state.galleryPhotos.isEmpty() -> GalleryContentState.Loading
        !state.loading && state.galleryPhotos.isEmpty() -> GalleryContentState.Empty
        else -> GalleryContentState.Content
    }

    val swipeState = rememberSwipeRefreshState(isRefreshing = state.pullRefreshing)

    SwipeRefresh(
        modifier = Modifier
            .fillMaxSize()
            .padding(paddingValues),
        state = swipeState,
        onRefresh = onPullRefresh,
        refreshTriggerDistance = PullRefreshTriggerDistance,
        indicator = { indicatorState, _ ->
            SwipeRefreshIndicator(
                state = indicatorState,
                refreshTriggerDistance = PullRefreshTriggerDistance,
                // 轻微下拉即显示，减少“拉很远才看到”。
                scale = false,
                backgroundColor = Color(0xFF1E2A3A),
                contentColor = Color(0xFF9EE5B0)
            )
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(GalleryBackground)
        ) {
            // 首屏从“空/加载”到“内容”时使用淡入过渡，减少突兀感。
            Crossfade(
                targetState = contentState,
                animationSpec = tween(durationMillis = 320),
                label = "gallery_content_transition"
            ) { target ->
                when (target) {
                    GalleryContentState.Loading -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            LoadingIndicator(visible = true)
                        }
                    }

                    GalleryContentState.Empty -> {
                        EmptyState(
                            title = "暂无照片",
                            subtitle = "点击下方按钮开始扫描",
                            modifier = Modifier.fillMaxSize(),
                            action = {
                                ActionButton(
                                    text = "立即扫描",
                                    onClick = onScanDefault
                                )
                            }
                        )
                    }

                    GalleryContentState.Content -> {
                        GalleryGrid(
                            entries = entries,
                            gridState = gridState,
                            loadingMore = state.loadingMore,
                            hasMore = state.hasMore,
                            adminToken = state.authToken,
                            onPhotoClick = onPhotoClick
                        )
                    }
                }
            }

            GroupModeSegment(
                currentMode = state.groupMode,
                onModeChange = onGroupModeChange,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // 内容区已含 bottomBar 内边距，这里仅保留小间距让分组条更贴近 tab。
                    .padding(bottom = 10.dp)
            )

            AnimatedVisibility(
                visible = state.message.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
            ) {
                Surface(
                    color = Color(0xCC202B38),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = state.message,
                        color = SegmentText,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FeaturePlaceholder(
    text: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GalleryGrid(
    entries: List<WallEntry>,
    gridState: LazyGridState,
    loadingMore: Boolean,
    hasMore: Boolean,
    adminToken: String?,
    onPhotoClick: (String) -> Unit
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 126.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        entries.forEach { entry ->
            when (entry) {
                is WallHeader -> {
                    item(
                        key = entry.key,
                        span = { GridItemSpan(maxLineSpan) }
                    ) {
                        GroupHeaderText(title = entry.title)
                    }
                }

                is WallPhoto -> {
                    item(key = entry.key) {
                        GalleryPhotoCell(
                            photo = entry.photo,
                            adminToken = adminToken,
                            onClick = { onPhotoClick(entry.photo.uid) }
                        )
                    }
                }
            }
        }

        item(
            key = "footer-loading",
            span = { GridItemSpan(maxLineSpan) }
        ) {
            FooterIndicator(
                loading = loadingMore,
                hasMore = hasMore
            )
        }
    }
}

@Composable
private fun GroupHeaderText(title: String) {
    Text(
        text = title,
        color = Color.White,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 6.dp, top = 10.dp, bottom = 6.dp)
    )
}

@Composable
private fun GalleryPhotoCell(
    photo: UnifiedPhotoItem,
    adminToken: String?,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val modelData = photo.localUri ?: photo.cloudPath?.let { path ->
        ApiConfig.buildPreviewUrl(
            path = path,
            size = "thumb",
            token = adminToken
        )
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(118.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(2.dp),
        color = Color(0xFF111A24)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(modelData)
                    // 缩略图淡入，避免图片瞬间“跳出来”。
                    .crossfade(220)
                    .build(),
                contentDescription = photo.fileName,
                // 使用裁切填满卡片，避免留白。
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            SyncStatusBadge(
                status = photo.syncStatus,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
            )
        }
    }
}

@Composable
private fun SyncStatusBadge(
    status: SyncStatus,
    modifier: Modifier = Modifier
) {
    if (status == SyncStatus.LOCAL_ONLY) {
        // 仅手机端不显示角标。
        return
    }
    val (icon, color, desc) = when (status) {
        SyncStatus.CLOUD_ONLY -> Triple(Icons.Default.Cloud, Color(0xCC2C6DCD), "仅云端")
        SyncStatus.BOTH -> Triple(Icons.Default.Check, Color(0xCC2E8E62), "双端")
        SyncStatus.LOCAL_ONLY -> Triple(Icons.Default.Cloud, Color.Transparent, "")
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = color
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = Color.White,
            modifier = Modifier.padding(4.dp).size(12.dp)
        )
    }
}

// 图库内容状态
private enum class GalleryContentState {
    Loading,
    Empty,
    Content
}

@Composable
private fun GroupModeSegment(
    currentMode: GroupMode,
    onModeChange: (GroupMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = SegmentedBackground
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SegmentButton(
                text = "年",
                selected = currentMode == GroupMode.YEAR,
                onClick = { onModeChange(GroupMode.YEAR) }
            )
            SegmentButton(
                text = "月",
                selected = currentMode == GroupMode.MONTH,
                onClick = { onModeChange(GroupMode.MONTH) }
            )
            SegmentButton(
                text = "日",
                selected = currentMode == GroupMode.DAY,
                onClick = { onModeChange(GroupMode.DAY) }
            )
            SegmentButton(
                text = "文件夹",
                selected = currentMode == GroupMode.NONE,
                onClick = { onModeChange(GroupMode.NONE) }
            )
        }
    }
}

@Composable
private fun SegmentButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) SegmentSelected else Color.Transparent,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            color = SegmentText,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun FooterIndicator(
    loading: Boolean,
    hasMore: Boolean
) {
    if (!loading || !hasMore) {
        Spacer(modifier = Modifier.height(1.dp))
        return
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = Color(0xFF9EE5B0)
        )
    }
}

@Composable
private fun InfinitePagingEffect(
    gridState: LazyGridState,
    entrySize: Int,
    loading: Boolean,
    loadingMore: Boolean,
    hasMore: Boolean,
    onLoadMore: () -> Unit
) {
    val latestLoadMore by rememberUpdatedState(newValue = onLoadMore)
    LaunchedEffect(gridState, entrySize, loading, loadingMore, hasMore) {
        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        }
            .map { lastIndex ->
                entrySize > 0 && lastIndex >= entrySize - 9
            }
            .distinctUntilChanged()
            .filter { shouldTrigger -> shouldTrigger }
            .collect {
                if (!loading && !loadingMore && hasMore) {
                    latestLoadMore()
                }
            }
    }
}

// 图库流条目
private sealed interface WallEntry {
    val key: String
}

private data class WallHeader(
    val title: String,
    override val key: String
) : WallEntry

private data class WallPhoto(
    val photo: UnifiedPhotoItem,
    override val key: String
) : WallEntry

private fun buildWallEntries(photos: List<UnifiedPhotoItem>, mode: GroupMode): List<WallEntry> {
    if (photos.isEmpty()) return emptyList()
    if (mode == GroupMode.NONE) {
        return photos.map { WallPhoto(it, "photo-${it.uid}") }
    }

    val grouped = linkedMapOf<String, MutableList<UnifiedPhotoItem>>()
    photos.forEach { photo ->
        val key = groupKey(photo.modifiedTs, mode)
        grouped.getOrPut(key) { mutableListOf() }.add(photo)
    }

    return grouped.flatMap { (key, items) ->
        listOf(WallHeader(title = groupTitle(key, mode), key = "header-$key")) +
            items.map { WallPhoto(it, "photo-${it.uid}") }
    }
}

private fun groupKey(timestampSec: Long, mode: GroupMode): String {
    val date = Instant.ofEpochSecond(timestampSec)
        .atZone(ZoneId.systemDefault())
        .toLocalDate()

    return when (mode) {
        GroupMode.DAY -> date.toString()
        GroupMode.WEEK -> {
            val weekFields = WeekFields.ISO
            val year = date.get(weekFields.weekBasedYear())
            val week = date.get(weekFields.weekOfWeekBasedYear())
            "$year-W${week.toString().padStart(2, '0')}"
        }

        GroupMode.MONTH -> date.format(DateTimeFormatter.ofPattern("yyyy-MM"))
        GroupMode.YEAR -> date.year.toString()
        GroupMode.NONE -> "all"
    }
}

private fun groupTitle(key: String, mode: GroupMode): String {
    return when (mode) {
        GroupMode.DAY -> {
            val date = java.time.LocalDate.parse(key)
            date.format(DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.SIMPLIFIED_CHINESE))
        }

        GroupMode.WEEK -> {
            val year = key.substringBefore("-W")
            val week = key.substringAfter("-W")
            "$year 年第 $week 周"
        }

        GroupMode.MONTH -> {
            val monthDate = java.time.YearMonth.parse(key)
            monthDate.format(DateTimeFormatter.ofPattern("yyyy年M月", Locale.SIMPLIFIED_CHINESE))
        }

        GroupMode.YEAR -> "$key 年"
        GroupMode.NONE -> "全部照片"
    }
}
