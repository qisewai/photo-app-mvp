package com.example.photoapp.ui.screens

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChangeConsumed
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import com.example.photoapp.data.model.AlbumBreadcrumbItem
import com.example.photoapp.data.model.AlbumChildFolderItem
import com.example.photoapp.data.model.AlbumRootItem
import com.example.photoapp.data.model.PhotoTimelineDayItem
import com.example.photoapp.data.model.SyncStatus
import com.example.photoapp.data.model.UnifiedPhotoItem
import com.example.photoapp.ui.GroupMode
import com.example.photoapp.ui.PhotoViewModel
import com.example.photoapp.ui.components.ActionButton
import com.example.photoapp.ui.components.EmptyState
import com.example.photoapp.ui.components.ImmersivePhotoViewer
import com.example.photoapp.ui.components.LoadingIndicator
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val SegmentedBackground = Color(0xCC151F2C)
private val SegmentSelected = Color(0xFF2D3A4C)
private val SegmentText = Color(0xFFD7DEE9)
private val PullRefreshTriggerDistance = 36.dp
private val GalleryLabelStartPadding = 10.dp
private val GalleryGridTopPadding = 4.dp
private val GalleryGridBottomPadding = 126.dp
private val QuickScrubberBottomPadding = GalleryGridBottomPadding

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
    Albums,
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

    val galleryGridState = rememberLazyGridState()
    val albumGridState = rememberLazyGridState()
    // 当前大图查看器选中的照片 UID。
    var viewerPhotoId by rememberSaveable { mutableStateOf<String?>(null) }
    // 大图来源：`false` 表示图库，`true` 表示相册目录。
    var viewerFromAlbum by rememberSaveable { mutableStateOf(false) }
    var bottomTab by rememberSaveable { mutableStateOf(BottomTab.Gallery) }

    val wallEntries = remember(state.galleryPhotos, state.groupMode) {
        buildWallEntries(state.galleryPhotos, state.groupMode)
    }
    val galleryPinnedDate by remember(wallEntries, state.groupMode, galleryGridState) {
        derivedStateOf {
            if (state.groupMode == GroupMode.NONE || wallEntries.isEmpty()) {
                null
            } else {
                resolveCurrentGroupTitle(
                    entries = wallEntries,
                    firstVisibleIndex = galleryGridState.firstVisibleItemIndex
                )
            }
        }
    }
    val albumEntrySize = remember(state.albumChildren, state.albumPhotos, state.albumParentFolder) {
        val fixedHeaders = 2 // 根目录选择 + 面包屑
        val parentAction = if (state.albumParentFolder.isNullOrBlank()) 0 else 1
        val sectionHeaders =
            (if (state.albumChildren.isEmpty()) 0 else 1) + (if (state.albumPhotos.isEmpty()) 0 else 1)
        fixedHeaders + parentAction + sectionHeaders + state.albumChildren.size + state.albumPhotos.size
    }

    // 切到非图片列表 tab 时关闭大图查看器，避免返回层级混乱。
    LaunchedEffect(bottomTab) {
        if (bottomTab != BottomTab.Gallery && bottomTab != BottomTab.Albums) {
            viewerPhotoId = null
        }
    }

    // 进入“相册”tab 时确保根目录与默认目录数据可用。
    LaunchedEffect(
        bottomTab,
        state.isLoggedIn,
        state.albumRoots,
        state.selectedAlbumRootId,
        state.albumLoading
    ) {
        if (bottomTab != BottomTab.Albums || !state.isLoggedIn) return@LaunchedEffect
        if (state.albumRoots.isEmpty() && !state.albumLoading) {
            viewModel.loadAlbumRoots(forceRefresh = true)
        } else if (state.selectedAlbumRootId == null && state.albumRoots.isNotEmpty() && !state.albumLoading) {
            viewModel.openAlbumRoot(state.albumRoots.first().id)
        }
    }

    BackHandler {
        when {
            viewerPhotoId != null -> viewerPhotoId = null
            bottomTab == BottomTab.Albums && state.albumCurrentFolder.isNotBlank() -> {
                viewModel.openAlbumParentFolder()
            }
            bottomTab != BottomTab.Gallery -> bottomTab = BottomTab.Gallery
            else -> onBack()
        }
    }

    Scaffold(
        topBar = {
            GalleryTopBar(
                currentTab = bottomTab,
                onOpenSettings = { bottomTab = BottomTab.Settings },
                galleryPinnedDate = galleryPinnedDate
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
                    gridState = galleryGridState,
                    entrySize = wallEntries.size,
                    loading = state.loading,
                    loadingMore = state.loadingMore,
                    hasMore = state.hasMore,
                    onLoadMore = { viewModel.loadNextPage() }
                )
                ReversePagingEffect(
                    gridState = galleryGridState,
                    loading = state.loading,
                    loadingMore = state.loadingMore,
                    hasMoreNewer = state.hasMoreNewer,
                    onLoadPrevious = { viewModel.loadPreviousPage() }
                )

                GalleryTabContent(
                    state = state,
                    entries = wallEntries,
                    gridState = galleryGridState,
                    paddingValues = paddingValues,
                    onPhotoClick = { photoUid ->
                        viewerFromAlbum = false
                        viewerPhotoId = photoUid
                    },
                    onGroupModeChange = { mode -> viewModel.changeGroupMode(mode) },
                    onScanDefault = { viewModel.scanDefaultDir() },
                    onPullRefresh = { viewModel.refresh(isPullRefresh = true) },
                    onSeekIndex = { index -> viewModel.seekToIndex(index) }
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

            BottomTab.Albums -> {
                InfinitePagingEffect(
                    gridState = albumGridState,
                    entrySize = albumEntrySize,
                    loading = state.albumLoading,
                    loadingMore = state.albumLoadingMore,
                    hasMore = state.albumHasMore,
                    onLoadMore = { viewModel.loadMoreAlbumPhotos() }
                )

                AlbumTabContent(
                    state = state,
                    gridState = albumGridState,
                    paddingValues = paddingValues,
                    onSelectRoot = { rootId -> viewModel.openAlbumRoot(rootId) },
                    onOpenFolder = { folder -> viewModel.openAlbumFolder(folder) },
                    onOpenParentFolder = { viewModel.openAlbumParentFolder() },
                    onPhotoClick = { photoUid ->
                        viewerFromAlbum = true
                        viewerPhotoId = photoUid
                    },
                    onPullRefresh = { viewModel.refreshAlbumFolder() },
                    onReloadRoots = { viewModel.loadAlbumRoots(forceRefresh = true) }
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

    val viewerPhotos = if (viewerFromAlbum) state.albumPhotos else state.galleryPhotos
    if (
        viewerPhotoId != null &&
        viewerPhotos.isNotEmpty() &&
        (bottomTab == BottomTab.Gallery || bottomTab == BottomTab.Albums)
    ) {
        val startIndex = viewerPhotos.indexOfFirst { it.uid == viewerPhotoId }.coerceAtLeast(0)
        ImmersivePhotoViewer(
            photos = viewerPhotos,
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
    onOpenSettings: () -> Unit,
    galleryPinnedDate: String?
) {
    val title = when (currentTab) {
        BottomTab.Gallery -> "图库"
        BottomTab.Search -> "搜索"
        BottomTab.Albums -> "相册"
        BottomTab.Settings -> "设置"
    }

    Column {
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
        if (currentTab == BottomTab.Gallery && !galleryPinnedDate.isNullOrBlank()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface
            ) {
                Text(
                    text = galleryPinnedDate,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(
                        start = GalleryLabelStartPadding,
                        end = 16.dp,
                        top = 8.dp,
                        bottom = 8.dp
                    )
                )
            }
        }
    }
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
            selected = selectedTab == BottomTab.Albums,
            onClick = { onSelect(BottomTab.Albums) },
            icon = { Icon(Icons.Default.Folder, contentDescription = "相册") },
            label = { Text("相册") }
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
    onPullRefresh: () -> Unit,
    onSeekIndex: (Int) -> Unit
) {
    // 图库主体状态：用于空态/加载态/内容态的平滑过渡。
    val contentState = when {
        state.loading && state.galleryPhotos.isEmpty() -> GalleryContentState.Loading
        !state.loading && state.galleryPhotos.isEmpty() -> GalleryContentState.Empty
        else -> GalleryContentState.Content
    }

    val swipeState = rememberSwipeRefreshState(isRefreshing = state.pullRefreshing)
    val scope = rememberCoroutineScope()
    var quickJumpJob by remember { mutableStateOf<Job?>(null) }
    var hideScrubberJob by remember { mutableStateOf<Job?>(null) }
    var showQuickScrubber by remember { mutableStateOf(false) }
    var scrubberDragging by remember { mutableStateOf(false) }
    // 时间轴索引：按“全量照片数量”映射比例，避免日期不连续导致滑块跳变。
    val timelineIndex = remember(state.timelineDays, state.timelineTotalPhotos) {
        buildTimelinePhotoIndex(state.timelineDays, state.timelineTotalPhotos)
    }
    val currentVisibleDayKey by remember(entries, gridState) {
        derivedStateOf {
            resolveCurrentVisibleDayKey(entries, gridState)
        }
    }
    val passiveScrubberRatio by remember(currentVisibleDayKey, timelineIndex) {
        derivedStateOf {
            timelineIndex?.ratioForDayKey(currentVisibleDayKey) ?: 0f
        }
    }

    fun showScrubberTemporarily() {
        if (timelineIndex == null || timelineIndex.totalPhotos <= 0) return
        showQuickScrubber = true
        hideScrubberJob?.cancel()
        if (!scrubberDragging) {
            hideScrubberJob = scope.launch {
                delay(1500)
                if (!scrubberDragging) {
                    showQuickScrubber = false
                }
            }
        }
    }

    LaunchedEffect(gridState, timelineIndex?.totalPhotos) {
        if (timelineIndex == null || timelineIndex.totalPhotos <= 0) return@LaunchedEffect
        snapshotFlow {
            gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
        }
            .drop(1)
            .distinctUntilChanged()
            .collect {
                showScrubberTemporarily()
            }
    }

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
                .background(MaterialTheme.colorScheme.background)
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

            if (timelineIndex != null && timelineIndex.totalPhotos > 0 && showQuickScrubber) {
                DateQuickScrubber(
                    timelineIndex = timelineIndex,
                    currentRatio = passiveScrubberRatio,
                    labelForIndex = { index ->
                        buildScrubberBubbleLabel(
                            timelineIndex.dayForIndex(index) ?: state.timelineMaxDay ?: state.timelineMinDay ?: ""
                        )
                    },
                    onSeekIndex = { targetIndex ->
                        quickJumpJob?.cancel()
                        quickJumpJob = scope.launch {
                            onSeekIndex(targetIndex)
                        }
                    },
                    onInteract = {
                        showScrubberTemporarily()
                    },
                    onDraggingChange = { dragging ->
                        scrubberDragging = dragging
                        if (!dragging) {
                            showScrubberTemporarily()
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(
                            end = 2.dp,
                            top = GalleryGridTopPadding,
                            // 滑块轨道贴近 tab 上沿，不跟随照片墙的额外底部留白。
                            bottom = QuickScrubberBottomPadding
                        )
                )
            }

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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumTabContent(
    state: com.example.photoapp.ui.PhotoUiState,
    gridState: LazyGridState,
    paddingValues: PaddingValues,
    onSelectRoot: (Long) -> Unit,
    onOpenFolder: (String) -> Unit,
    onOpenParentFolder: () -> Unit,
    onPhotoClick: (String) -> Unit,
    onPullRefresh: () -> Unit,
    onReloadRoots: () -> Unit
) {
    val swipeState = rememberSwipeRefreshState(isRefreshing = state.albumLoading)
    val hasRoots = state.albumRoots.isNotEmpty()
    val hasSelectedRoot = state.selectedAlbumRootId != null

    SwipeRefresh(
        modifier = Modifier
            .fillMaxSize()
            .padding(paddingValues),
        state = swipeState,
        onRefresh = {
            if (hasSelectedRoot) onPullRefresh() else onReloadRoots()
        },
        refreshTriggerDistance = PullRefreshTriggerDistance,
        indicator = { indicatorState, _ ->
            SwipeRefreshIndicator(
                state = indicatorState,
                refreshTriggerDistance = PullRefreshTriggerDistance,
                scale = false,
                backgroundColor = Color(0xFF1E2A3A),
                contentColor = Color(0xFF9EE5B0)
            )
        }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            when {
                !hasRoots && !state.albumLoading -> {
                    EmptyState(
                        title = "暂无可浏览目录",
                        subtitle = "请先在设置里添加扫描目录并执行扫描",
                        modifier = Modifier.fillMaxSize(),
                        action = {
                            ActionButton(
                                text = "刷新目录",
                                onClick = onReloadRoots
                            )
                        }
                    )
                }

                hasRoots && !hasSelectedRoot && state.albumLoading -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        LoadingIndicator(visible = true)
                    }
                }

                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 20.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        item(
                            key = "album-roots",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            AlbumRootSelector(
                                roots = state.albumRoots,
                                selectedRootId = state.selectedAlbumRootId,
                                onSelectRoot = onSelectRoot
                            )
                        }

                        item(
                            key = "album-breadcrumbs",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            AlbumBreadcrumbBar(
                                breadcrumbs = state.albumBreadcrumbs,
                                onOpenFolder = onOpenFolder
                            )
                        }

                        if (!state.albumParentFolder.isNullOrBlank()) {
                            item(
                                key = "album-parent-action",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                        .clickable(onClick = onOpenParentFolder),
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0xFF172130)
                                ) {
                                    Text(
                                        text = "返回上级目录",
                                        color = Color(0xFFD7DEE9),
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                }
                            }
                        }

                        if (state.albumChildren.isNotEmpty()) {
                            item(
                                key = "album-folder-title",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                GroupHeaderText(title = "文件夹")
                            }
                            state.albumChildren.forEach { folder ->
                                item(key = "album-folder-${folder.relativePath}") {
                                    AlbumFolderCell(
                                        folder = folder,
                                        adminToken = state.authToken,
                                        onClick = { onOpenFolder(folder.relativePath) }
                                    )
                                }
                            }
                        }

                        if (state.albumPhotos.isNotEmpty()) {
                            item(
                                key = "album-photo-title",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                GroupHeaderText(title = "照片")
                            }
                            state.albumPhotos.forEach { photo ->
                                item(key = "album-photo-${photo.uid}") {
                                    GalleryPhotoCell(
                                        photo = photo,
                                        adminToken = state.authToken,
                                        onClick = { onPhotoClick(photo.uid) }
                                    )
                                }
                            }
                        }

                        if (
                            !state.albumLoading &&
                            state.albumChildren.isEmpty() &&
                            state.albumPhotos.isEmpty()
                        ) {
                            item(
                                key = "album-empty-folder",
                                span = { GridItemSpan(maxLineSpan) }
                            ) {
                                Text(
                                    text = "当前目录暂无内容",
                                    color = Color(0xFF9AA6B4),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp)
                                )
                            }
                        }

                        item(
                            key = "album-footer-loading",
                            span = { GridItemSpan(maxLineSpan) }
                        ) {
                            FooterIndicator(
                                loading = state.albumLoadingMore,
                                hasMore = state.albumHasMore
                            )
                        }
                    }
                }
            }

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
private fun AlbumRootSelector(
    roots: List<AlbumRootItem>,
    selectedRootId: Long?,
    onSelectRoot: (Long) -> Unit
) {
    val scrollState = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        roots.forEach { root ->
            val selected = root.id == selectedRootId
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (selected) Color(0xFF2D3A4C) else Color(0xFF172130),
                modifier = Modifier.clickable { onSelectRoot(root.id) }
            ) {
                Text(
                    text = root.rootPath,
                    color = Color(0xFFD7DEE9),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun AlbumBreadcrumbBar(
    breadcrumbs: List<AlbumBreadcrumbItem>,
    onOpenFolder: (String) -> Unit
) {
    val scrollState = rememberScrollState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (breadcrumbs.isEmpty()) {
            Text(
                text = "根目录",
                color = Color(0xFFD7DEE9),
                style = MaterialTheme.typography.bodyMedium
            )
        } else {
            breadcrumbs.forEachIndexed { index, crumb ->
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0xFF111A24),
                    modifier = Modifier.clickable { onOpenFolder(crumb.relativePath) }
                ) {
                    Text(
                        text = crumb.name,
                        color = Color(0xFFD7DEE9),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                if (index < breadcrumbs.lastIndex) {
                    Text(
                        text = "/",
                        color = Color(0xFF8E9AA8),
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumFolderCell(
    folder: AlbumChildFolderItem,
    adminToken: String?,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    // 使用目录封面图预览 URL，没有封面时显示纯色占位。
    val coverModel = folder.coverPath?.let { path ->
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
        shape = RoundedCornerShape(6.dp),
        color = Color(0xFF111A24)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (coverModel != null) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(coverModel)
                        .crossfade(180)
                        .build(),
                    contentDescription = folder.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = if (coverModel == null) 0.18f else 0.32f))
            )
            Icon(
                imageVector = Icons.Default.Folder,
                contentDescription = "文件夹",
                tint = Color.White,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Text(
                    text = folder.name,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${folder.photoCount} 张",
                    color = Color(0xCCFFFFFF),
                    style = MaterialTheme.typography.labelSmall
                )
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
        contentPadding = PaddingValues(
            start = 4.dp,
            end = 4.dp,
            top = GalleryGridTopPadding,
            bottom = GalleryGridBottomPadding
        ),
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
        modifier = Modifier.padding(
            start = GalleryLabelStartPadding - 4.dp,
            top = 10.dp,
            bottom = 6.dp
        )
    )
}

@Composable
private fun DateQuickScrubber(
    timelineIndex: TimelinePhotoIndex,
    currentRatio: Float,
    labelForIndex: (Int) -> String,
    onSeekIndex: (Int) -> Unit,
    onInteract: () -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    if (timelineIndex.totalPhotos <= 0) return

    val safeCurrentRatio = currentRatio.coerceIn(0f, 1f)
    val scope = rememberCoroutineScope()
    var railHeightPx by remember { mutableStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    var previewRatio by remember { mutableStateOf(safeCurrentRatio) }
    var seekHolding by remember { mutableStateOf(false) }
    var seekReleaseJob by remember { mutableStateOf<Job?>(null) }
    val density = LocalDensity.current
    val trackTouchWidth = 44.dp
    val handleWidth = 36.dp
    val handleHeight = 52.dp
    val blueStripWidth = 3.dp
    val blueStripHeight = 58.dp
    val handleHeightPx = with(density) { handleHeight.toPx() }
    val blueStripHeightPx = with(density) { blueStripHeight.toPx() }
    val handleHitSlopPx = with(density) { 14.dp.toPx() } // 把手额外命中范围，便于单手抓取

    LaunchedEffect(safeCurrentRatio, dragging, seekHolding) {
        if (!dragging && !seekHolding) {
            previewRatio = safeCurrentRatio
        }
    }
    LaunchedEffect(safeCurrentRatio, seekHolding) {
        if (seekHolding && abs(safeCurrentRatio - previewRatio) < 0.02f) {
            seekHolding = false
        }
    }

    fun ratioFromY(y: Float): Float {
        val effectiveTravel = (railHeightPx - handleHeightPx).coerceAtLeast(1f)
        val centered = (y - handleHeightPx / 2f).coerceIn(0f, effectiveTravel)
        return (centered / effectiveTravel).coerceIn(0f, 1f)
    }

    fun updatePreviewByY(y: Float) {
        onInteract()
        previewRatio = ratioFromY(y)
    }

    fun indexForRatio(ratio: Float): Int {
        val total = timelineIndex.totalPhotos
        if (total <= 1) return 0
        // 顶部 ratio=0 => index=0（最新）；底部 ratio=1 => index=total-1（最旧）。
        return (ratio.coerceIn(0f, 1f) * (total - 1).toFloat()).roundToInt().coerceIn(0, total - 1)
    }

    fun commitSeek(ratio: Float) {
        previewRatio = ratio
        seekHolding = true
        seekReleaseJob?.cancel()
        // 若网络较慢，最多保留 1.2s，避免滑块永久“锁住”。
        seekReleaseJob = scope.launch {
            delay(1200)
            seekHolding = false
        }
        onSeekIndex(indexForRatio(ratio))
    }

    val activeRatioTarget = if (dragging || seekHolding) previewRatio else safeCurrentRatio
    // 被动滚动时做短时插值，避免滑块跳动感。
    val activeRatio by animateFloatAsState(
        targetValue = activeRatioTarget,
        animationSpec = tween(durationMillis = 70),
        label = "quick_scrubber_ratio"
    )
    val activeIndex = if (dragging) indexForRatio(previewRatio) else indexForRatio(activeRatio)
    val thumbTravelPx = (railHeightPx - handleHeightPx).coerceAtLeast(0f)
    val blueStripTravelPx = (railHeightPx - blueStripHeightPx).coerceAtLeast(0f)
    val thumbTranslationY = thumbTravelPx * activeRatio
    val blueStripTranslationY = blueStripTravelPx * activeRatio
    var bubbleHeightPx by remember { mutableStateOf(0f) }
    val bubbleTranslationY = if (bubbleHeightPx <= 0f) {
        thumbTranslationY
    } else {
        (thumbTranslationY + (handleHeightPx - bubbleHeightPx) / 2f)
            .coerceIn(0f, (railHeightPx - bubbleHeightPx).coerceAtLeast(0f))
    }

    // 手势协程中要读取这些会变的值，避免捕获旧值导致“第一次正常，后续异常”。
    val latestRailHeightPx by rememberUpdatedState(railHeightPx)
    val latestActiveRatio by rememberUpdatedState(activeRatio)

    Box(
        modifier = modifier
            .width(188.dp)
            .fillMaxHeight()
    ) {
        AnimatedVisibility(
            visible = dragging,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 38.dp)
                .graphicsLayer {
                    translationY = bubbleTranslationY
                }
                .onSizeChanged { bubbleHeightPx = it.height.toFloat() }
        ) {
            Surface(
                color = Color(0xF0222D3A),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = labelForIndex(activeIndex),
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        Box(
            modifier = Modifier
                // 仅保留滑块命中区域，不渲染轨道线。
                .width(trackTouchWidth)
                .fillMaxHeight()
                .align(Alignment.CenterEnd)
                .onSizeChanged { size ->
                    railHeightPx = size.height.toFloat().coerceAtLeast(1f)
                }
                .pointerInput(timelineIndex.totalPhotos) {
                    // 关键点：
                    // 1) 只有按到把手附近才接管拖拽并消费事件，否则让照片墙正常滚动。
                    // 2) 非把手区域支持轻触跳转，但不会阻塞滚动手势。
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val rail = latestRailHeightPx.coerceAtLeast(1f)
                        val travel = (rail - handleHeightPx).coerceAtLeast(0f)
                        val centerY = travel * latestActiveRatio + handleHeightPx / 2f
                        val isHandleHit =
                            abs(down.position.y - centerY) <= (handleHeightPx / 2f + handleHitSlopPx)

                        if (isHandleHit) {
                            dragging = true
                            onDraggingChange(true)
                            updatePreviewByY(down.position.y)

                            try {
                                drag(down.id) { change ->
                                    // 把手拖拽时才消费事件，避免阻塞照片墙滚动。
                                    change.consume()
                                    updatePreviewByY(change.position.y)
                                }
                                val ratio = previewRatio
                                commitSeek(ratio)
                            } finally {
                                // 确保任何取消场景下都能释放拖拽态，避免后续滚动被误判。
                                dragging = false
                                onDraggingChange(false)
                            }
                        } else {
                            // 不在把手命中范围：不消费事件，让底层 LazyVerticalGrid/SwipeRefresh 自然处理滚动。
                            val slop = viewConfiguration.touchSlop
                            var maxMove = 0f
                            var consumedByScroll = false

                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (change.positionChangeConsumed()) {
                                    consumedByScroll = true
                                }
                                val delta = change.positionChange()
                                maxMove = max(maxMove, delta.getDistance())

                                if (change.changedToUpIgnoreConsumed()) {
                                    // 只有“基本没移动”且没被滚动消费时，才认为是 tap 跳转。
                                    if (!consumedByScroll && maxMove < slop) {
                                        val ratio = ratioFromY(down.position.y)
                                        previewRatio = ratio
                                        onInteract()
                                        commitSeek(ratio)
                                    }
                                    break
                                }
                                if (maxMove >= slop) {
                                    // 已经是滚动/拖动手势了，放弃 tap 识别。
                                    break
                                }
                            }
                        }
                    }
                }
        ) {
            // 右侧蓝色细条，模拟参考样式的边缘高亮。
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .width(blueStripWidth)
                    .height(blueStripHeight)
                    .graphicsLayer {
                        translationY = blueStripTranslationY
                    }
                    .background(Color(0xFF1E8BFF))
            )
            Surface(
                modifier = Modifier
                    // 右侧贴边，形成“左圆右直角”的把手视觉。
                    .align(Alignment.TopEnd)
                    .width(handleWidth)
                    .height(handleHeight)
                    .graphicsLayer {
                        translationY = thumbTranslationY
                        alpha = if (dragging) 1f else 0.94f
                    },
                shape = RoundedCornerShape(
                    topStart = 14.dp,
                    topEnd = 0.dp,
                    bottomStart = 14.dp,
                    bottomEnd = 0.dp
                ),
                color = Color(0xE62C3442)
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowUp,
                        contentDescription = "上一个日期",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "下一个日期",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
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
        // 图片未加载完成时使用主题背景色，避免滑动时出现突兀色块。
        color = MaterialTheme.colorScheme.background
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
                text = "天",
                selected = currentMode == GroupMode.DAY,
                onClick = { onModeChange(GroupMode.DAY) }
            )
            SegmentButton(
                text = "周",
                selected = currentMode == GroupMode.WEEK,
                onClick = { onModeChange(GroupMode.WEEK) }
            )
            SegmentButton(
                text = "月",
                selected = currentMode == GroupMode.MONTH,
                onClick = { onModeChange(GroupMode.MONTH) }
            )
            SegmentButton(
                text = "年",
                selected = currentMode == GroupMode.YEAR,
                onClick = { onModeChange(GroupMode.YEAR) }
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

@Composable
private fun ReversePagingEffect(
    gridState: LazyGridState,
    loading: Boolean,
    loadingMore: Boolean,
    hasMoreNewer: Boolean,
    onLoadPrevious: () -> Unit
) {
    val latestLoadPrevious by rememberUpdatedState(newValue = onLoadPrevious)
    LaunchedEffect(gridState, loading, loadingMore, hasMoreNewer) {
        snapshotFlow {
            gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
        }
            .drop(1)
            .map { (index, offset) ->
                // 靠近顶部时触发向“更新”方向补页。
                index <= 6 && offset <= 80
            }
            .distinctUntilChanged()
            .filter { shouldTrigger -> shouldTrigger }
            .collect {
                if (!loading && !loadingMore && hasMoreNewer) {
                    latestLoadPrevious()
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

private data class TimelineRange(
    val minDay: LocalDate, // 时间轴起点（含）
    val maxDay: LocalDate, // 时间轴终点（含）
    val spanDays: Long // 日期跨度（天）
)

/**
 * 时间轴索引（按“全量照片序号”映射滑块比例）。
 *
 * 设计目标：
 * - 日期可能不连续（例如 9 月直接跳到 4 月），但照片序列是连续的；
 * - 滑块应代表“全量照片进度”，而不是“连续日期进度”。
 */
private data class TimelinePhotoIndex(
    val totalPhotos: Int, // 全量照片数
    val dayKeysDesc: List<String>, // 日期桶（最新 -> 最旧），格式 yyyy-MM-dd
    val cumulativeEnds: IntArray, // 前缀和（不含 0），用于 index -> day 二分查找
    val dayStartIndex: Map<String, Int> // day -> 当天在全局照片序列中的起始序号（0=最新）
) {
    fun dayForIndex(index: Int): String? {
        if (totalPhotos <= 0 || dayKeysDesc.isEmpty()) return null
        val safe = index.coerceIn(0, totalPhotos - 1)
        // 找到第一个 cumulativeEnd > index 的桶
        var lo = 0
        var hi = cumulativeEnds.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (safe < cumulativeEnds[mid]) {
                ans = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        return if (ans in dayKeysDesc.indices) dayKeysDesc[ans] else null
    }

    fun ratioForDayKey(dayKey: String?): Float {
        if (totalPhotos <= 1) return 0f
        val startIndex = dayStartIndex[dayKey] ?: return 0f
        return (startIndex.toFloat() / (totalPhotos - 1).toFloat()).coerceIn(0f, 1f)
    }
}

private fun buildTimelinePhotoIndex(
    days: List<PhotoTimelineDayItem>,
    totalPhotosFromApi: Int
): TimelinePhotoIndex? {
    if (days.isEmpty()) return null
    // 后端目前按 day ASC 返回，这里统一按 day DESC（最新->最旧）处理。
    val sortedDesc = days
        .filter { it.day.isNotBlank() && it.count > 0 }
        .sortedByDescending { it.day }
    if (sortedDesc.isEmpty()) return null

    val cumulativeEnds = IntArray(sortedDesc.size)
    val dayKeysDesc = ArrayList<String>(sortedDesc.size)
    val dayStartIndex = LinkedHashMap<String, Int>(sortedDesc.size)

    var sum = 0
    for ((i, item) in sortedDesc.withIndex()) {
        val start = sum
        sum += item.count.coerceAtLeast(0)
        cumulativeEnds[i] = sum
        dayKeysDesc.add(item.day)
        dayStartIndex[item.day] = start
    }
    val total = when {
        totalPhotosFromApi > 0 -> totalPhotosFromApi
        else -> sum
    }.coerceAtLeast(0)

    if (total <= 0) return null
    return TimelinePhotoIndex(
        totalPhotos = total,
        dayKeysDesc = dayKeysDesc,
        cumulativeEnds = cumulativeEnds,
        dayStartIndex = dayStartIndex
    )
}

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

private fun resolveCurrentGroupTitle(
    entries: List<WallEntry>,
    firstVisibleIndex: Int
): String? {
    if (entries.isEmpty()) return null
    val safeIndex = firstVisibleIndex.coerceIn(0, entries.lastIndex)
    for (index in safeIndex downTo 0) {
        val entry = entries[index]
        if (entry is WallHeader) {
            return entry.title
        }
    }
    return null
}

private fun buildTimelineRange(minDay: String?, maxDay: String?): TimelineRange? {
    val min = parseDayKey(minDay) ?: return null
    val max = parseDayKey(maxDay) ?: return null
    if (max.isBefore(min)) return null
    return TimelineRange(
        minDay = min,
        maxDay = max,
        spanDays = ChronoUnit.DAYS.between(min, max)
    )
}

private fun parseDayKey(dayKey: String?): LocalDate? {
    if (dayKey.isNullOrBlank()) return null
    return runCatching { LocalDate.parse(dayKey, DateTimeFormatter.ISO_LOCAL_DATE) }.getOrNull()
}

private fun resolveDayFromRatio(range: TimelineRange, ratio: Float): LocalDate {
    val safeRatio = ratio.coerceIn(0f, 1f)
    if (range.spanDays <= 0L) return range.minDay
    // 比例反向映射：顶部=最新日期，底部=最旧日期。
    val offset = (range.spanDays.toDouble() * (1.0 - safeRatio.toDouble())).toLong()
    return range.minDay.plusDays(offset.coerceIn(0L, range.spanDays))
}

private fun ratioForDay(range: TimelineRange, dayKey: String?): Float {
    val day = parseDayKey(dayKey) ?: return 0f
    if (range.spanDays <= 0L) return 0f
    val clamped = when {
        day.isBefore(range.minDay) -> range.minDay
        day.isAfter(range.maxDay) -> range.maxDay
        else -> day
    }
    val offset = ChronoUnit.DAYS.between(range.minDay, clamped).coerceAtLeast(0L)
    // 被动跟随同样使用反向比例，保证顶部=新、底部=旧。
    return (1f - (offset.toFloat() / range.spanDays.toFloat())).coerceIn(0f, 1f)
}

private fun resolveCurrentVisibleDayKey(
    entries: List<WallEntry>,
    gridState: LazyGridState
): String? {
    if (entries.isEmpty()) return null
    // 先用当前可见区域内“最靠上”的照片项作为锚点，避免分页加载时索引推断抖动。
    val visibleItems = gridState.layoutInfo.visibleItemsInfo
        .sortedBy { it.index }
    for (item in visibleItems) {
        val safeIndex = item.index.coerceIn(0, entries.lastIndex)
        val entry = entries[safeIndex]
        if (entry is WallPhoto) {
            return groupKey(entry.photo.modifiedTs, GroupMode.DAY)
        }
    }

    val safeFirstIndex = gridState.firstVisibleItemIndex.coerceIn(0, entries.lastIndex)
    // 兜底：从当前位置向上找，保持与置顶日期条一致的稳定方向。
    for (index in safeFirstIndex downTo 0) {
        val entry = entries[index]
        if (entry is WallPhoto) {
            return groupKey(entry.photo.modifiedTs, GroupMode.DAY)
        }
    }
    // 最后再向下找，防止首屏全是分组头时拿不到日期。
    for (index in safeFirstIndex..entries.lastIndex) {
        val entry = entries[index]
        if (entry is WallPhoto) {
            return groupKey(entry.photo.modifiedTs, GroupMode.DAY)
        }
    }
    return null
}

private fun buildScrubberBubbleLabel(dayKey: String): String {
    val day = parseDayKey(dayKey) ?: return dayKey
    return day.format(DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE", Locale.SIMPLIFIED_CHINESE))
}
