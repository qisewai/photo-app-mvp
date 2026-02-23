package com.example.photoapp.ui.screens

import android.Manifest
import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Log
import android.util.Size
import android.widget.Toast
import androidx.collection.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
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
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.google.accompanist.swiperefresh.SwipeRefresh
import com.google.accompanist.swiperefresh.SwipeRefreshIndicator
import com.google.accompanist.swiperefresh.rememberSwipeRefreshState
import com.example.photoapp.data.api.ApiConfig
import com.example.photoapp.data.model.AlbumBreadcrumbItem
import com.example.photoapp.data.model.AlbumChildFolderItem
import com.example.photoapp.data.model.AlbumRootItem
import com.example.photoapp.data.model.SyncStatus
import com.example.photoapp.data.model.UnifiedTimelineDaySlot
import com.example.photoapp.data.model.UnifiedPhotoItem
import com.example.photoapp.ui.GroupMode
import com.example.photoapp.ui.MediaFilter
import com.example.photoapp.ui.PhotoViewModel
import com.example.photoapp.ui.TagSourceFilter
import com.example.photoapp.ui.components.ActionButton
import com.example.photoapp.ui.components.EmptyState
import com.example.photoapp.ui.components.ImmersivePhotoViewer
import com.example.photoapp.ui.components.LoadingIndicator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Locale
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val PullRefreshTriggerDistance = 36.dp
private val GalleryLabelStartPadding = 10.dp
private val GalleryGridTopPadding = 4.dp
private val GalleryGridBottomPadding = 126.dp
private val QuickScrubberBottomPadding = 0.dp // 轨道底边贴住 tab 上沿
private const val VisibleRangeDispatchDebounceMs = 180L
private const val LocalThumbCacheMaxKb = 24 * 1024 // 24MB
private const val ThumbLogTag = "GalleryThumb"
private const val ThumbNetworkResumeDelayMs = 160L
private const val LocalThumbOversampleFactor = 1.35f
// 系统缩略图最低可接受清晰度比例，过低则回退到 Coil 精确解码。
private const val LocalThumbMinAcceptRatio = 0.85f
private const val GalleryDefaultColumns = 3
private const val GalleryMinColumns = 1
private const val GalleryMaxColumns = 5
private const val GalleryPinchTriggerRatio = 0.12f

/**
 * 构建读取本地照片所需权限列表（按 Android 版本区分）。
 */
private fun buildPhotoReadPermissions(): Array<String> {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        )
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

private object LocalThumbCache {
    // 本地缩略图内存缓存：减少快速滑动时重复解码。
    private val cache = object : LruCache<String, Bitmap>(LocalThumbCacheMaxKb) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

/**
 * 主界面导航
 */
@Composable
fun PhotoApp(
    viewModel: PhotoViewModel = viewModel()
) {
    val uiState = viewModel.uiState
    val context = LocalContext.current
    val photoPermissions = remember { buildPhotoReadPermissions() }
    val photoPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // 授权成功后立即刷新图库与备份目录，避免“已授权但列表仍为空”。
        if (viewModel.hasPhotoReadPermission()) {
            viewModel.refresh()
            viewModel.refreshBackupBuckets()
        }
    }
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

    LaunchedEffect(uiState.authInitialized, uiState.isLoggedIn) {
        if (!uiState.authInitialized || !uiState.isLoggedIn) return@LaunchedEffect
        if (viewModel.hasPhotoReadPermission()) return@LaunchedEffect
        photoPermissionLauncher.launch(photoPermissions)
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
    val searchGridState = rememberLazyGridState()
    val albumGridState = rememberLazyGridState()
    // 当前大图查看器选中的照片 UID。
    var viewerPhotoId by rememberSaveable { mutableStateOf<String?>(null) }
    // 大图来源：`false` 表示图库，`true` 表示相册目录。
    var viewerFromAlbum by rememberSaveable { mutableStateOf(false) }
    // 大图来源：`true` 表示搜索结果。
    var viewerFromSearch by rememberSaveable { mutableStateOf(false) }
    // 共享元素起点：记录被点击缩略图在窗口中的位置。
    var viewerLaunchBounds by remember { mutableStateOf<Rect?>(null) }
    // 每次打开详情递增，用于强制重建详情组件，避免内部状态残留。
    var viewerSessionToken by remember { mutableIntStateOf(0) }
    var bottomTab by rememberSaveable { mutableStateOf(BottomTab.Gallery) }
    // 照片墙列数：默认 3，支持双指缩放在 1~5 之间切换。
    var galleryColumnCount by rememberSaveable { mutableIntStateOf(GalleryDefaultColumns) }

    val filteredGalleryPhotos = remember(state.galleryPhotos, state.mediaFilter) {
        filterPhotosByMedia(state.galleryPhotos, state.mediaFilter)
    }
    val timelineDaysForWall = remember(state.mediaFilter, state.unifiedTimelineDays) {
        if (state.mediaFilter == MediaFilter.ALL) state.unifiedTimelineDays else emptyList()
    }
    val wallEntries = remember(filteredGalleryPhotos, state.groupMode, timelineDaysForWall) {
        buildWallEntries(
            photos = filteredGalleryPhotos,
            mode = state.groupMode,
            timelineDays = timelineDaysForWall
        )
    }
    // 照片墙全局槽位映射：`xx/xxx` 使用该映射，避免受详情子列表长度影响而抖动。
    val wallIndexInfo = remember(wallEntries) {
        var slotIndex = 0
        val photoSlotIndexByUid = linkedMapOf<String, Int>()
        wallEntries.forEach { entry ->
            when (entry) {
                is WallPhoto -> {
                    slotIndex += 1
                    photoSlotIndexByUid[entry.photo.uid] = slotIndex
                }
                is WallPlaceholder -> {
                    // 占位同样占据一个照片槽位，保证总数与照片墙范围一致。
                    slotIndex += 1
                }
                is WallHeader -> Unit
            }
        }
        photoSlotIndexByUid to slotIndex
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
        if (
            bottomTab != BottomTab.Gallery &&
            bottomTab != BottomTab.Search &&
            bottomTab != BottomTab.Albums
        ) {
            viewerPhotoId = null
            viewerLaunchBounds = null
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
            viewerPhotoId != null -> {
                viewerPhotoId = null
                viewerLaunchBounds = null
            }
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
                galleryPinnedDate = galleryPinnedDate,
                mediaFilter = state.mediaFilter,
                onMediaFilterChange = { filter -> viewModel.changeMediaFilter(filter) }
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
                GalleryTabContent(
                    state = state,
                    entries = wallEntries,
                    gridState = galleryGridState,
                    paddingValues = paddingValues,
                    onPhotoClick = { photoUid, bounds ->
                        viewerFromAlbum = false
                        viewerFromSearch = false
                        // 仅使用本次点击实时 bounds，避免使用陈旧缓存导致起点错位。
                        viewerLaunchBounds = bounds.takeIf(::isValidLaunchBounds)
                        viewerSessionToken += 1
                        // photoId 最后设置，避免中间状态提前触发旧会话渲染导致首帧闪动。
                        viewerPhotoId = photoUid
                    },
                    onGroupModeChange = { mode -> viewModel.changeGroupMode(mode) },
                    onScanDefault = { viewModel.scanDefaultDir() },
                    onPullRefresh = { viewModel.refresh(isPullRefresh = true) },
                    onSeekDay = { day -> viewModel.seekToDay(day) },
                    galleryColumnCount = galleryColumnCount,
                    onGalleryColumnCountChange = { next ->
                        galleryColumnCount = next.coerceIn(GalleryMinColumns, GalleryMaxColumns)
                    },
                    onVisibleCloudRangeChange = { start, end ->
                        viewModel.ensureCloudWindowForRange(startIndex = start, endIndex = end)
                    }
                )
            }

            BottomTab.Search -> {
                SearchTabContent(
                    state = state,
                    gridState = searchGridState,
                    paddingValues = paddingValues,
                    onKeywordChange = { keyword -> viewModel.updateSearchKeyword(keyword) },
                    onAddTag = { tag -> viewModel.addSearchTag(tag) },
                    onRemoveTag = { tag -> viewModel.removeSearchTag(tag) },
                    onClearTags = { viewModel.clearSearchTags() },
                    onSourceFilterChange = { filter -> viewModel.changeSearchTagSourceFilter(filter) },
                    onPhotoClick = { photoUid, bounds ->
                        viewerFromAlbum = false
                        viewerFromSearch = true
                        viewerLaunchBounds = bounds.takeIf(::isValidLaunchBounds)
                        viewerSessionToken += 1
                        viewerPhotoId = photoUid
                    }
                )
            }

            BottomTab.Albums -> {
                InfinitePagingEffect(
                    gridState = albumGridState,
                    entrySize = albumEntrySize,
                    loading = state.albumLoading,
                    loadingMore = state.albumLoadingMore,
                    enabled = true,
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
                    onPhotoClick = { photoUid, bounds ->
                        viewerFromAlbum = true
                        viewerFromSearch = false
                        // 仅使用本次点击实时 bounds，避免使用陈旧缓存导致起点错位。
                        viewerLaunchBounds = bounds.takeIf(::isValidLaunchBounds)
                        viewerSessionToken += 1
                        // photoId 最后设置，避免中间状态提前触发旧会话渲染导致首帧闪动。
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

    val viewerPhotos = when {
        viewerFromAlbum -> state.albumPhotos
        viewerFromSearch -> state.searchResults
        else -> filteredGalleryPhotos
    }
    // 搜索/相册来源使用子列表计数；仅图库沿用照片墙全局序号。
    val viewerDisplayIndexByUid = if (!viewerFromAlbum && !viewerFromSearch) {
        wallIndexInfo.first
    } else {
        emptyMap()
    }
    val viewerDisplayTotalCount = if (!viewerFromAlbum && !viewerFromSearch) {
        wallIndexInfo.second
    } else {
        null
    }
    if (
        viewerPhotoId != null &&
        viewerPhotos.isNotEmpty() &&
        (bottomTab == BottomTab.Gallery || bottomTab == BottomTab.Search || bottomTab == BottomTab.Albums)
    ) {
        val startIndex = viewerPhotos.indexOfFirst { it.uid == viewerPhotoId }.coerceAtLeast(0)
        key(viewerSessionToken) {
            ImmersivePhotoViewer(
                photos = viewerPhotos,
                startIndex = startIndex,
                // 详情页显示使用“照片墙全局槽位”计数，不随详情子列表变化。
                displayIndexByUid = viewerDisplayIndexByUid,
                displayTotalCount = viewerDisplayTotalCount,
                onDismiss = {
                    viewerPhotoId = null
                    viewerLaunchBounds = null
                },
                launchBoundsInWindow = viewerLaunchBounds,
                openSessionToken = viewerSessionToken,
                adminToken = state.authToken
            )
        }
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
    galleryPinnedDate: String?,
    mediaFilter: MediaFilter,
    onMediaFilterChange: (MediaFilter) -> Unit
) {
    var filterMenuExpanded by remember { mutableStateOf(false) }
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
                    Box {
                        IconButton(onClick = { filterMenuExpanded = true }) {
                            Icon(Icons.Default.FilterList, contentDescription = "媒体筛选")
                        }
                        DropdownMenu(
                            expanded = filterMenuExpanded,
                            onDismissRequest = { filterMenuExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("全部") },
                                onClick = {
                                    onMediaFilterChange(MediaFilter.ALL)
                                    filterMenuExpanded = false
                                },
                                trailingIcon = {
                                    if (mediaFilter == MediaFilter.ALL) {
                                        Icon(Icons.Default.Check, contentDescription = null)
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("图片") },
                                onClick = {
                                    onMediaFilterChange(MediaFilter.IMAGE)
                                    filterMenuExpanded = false
                                },
                                trailingIcon = {
                                    if (mediaFilter == MediaFilter.IMAGE) {
                                        Icon(Icons.Default.Check, contentDescription = null)
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("视频") },
                                onClick = {
                                    onMediaFilterChange(MediaFilter.VIDEO)
                                    filterMenuExpanded = false
                                },
                                trailingIcon = {
                                    if (mediaFilter == MediaFilter.VIDEO) {
                                        Icon(Icons.Default.Check, contentDescription = null)
                                    }
                                }
                            )
                        }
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
    onPhotoClick: (String, Rect?) -> Unit,
    onGroupModeChange: (GroupMode) -> Unit,
    onScanDefault: () -> Unit,
    onPullRefresh: () -> Unit,
    onSeekDay: (String) -> Unit,
    galleryColumnCount: Int,
    onGalleryColumnCountChange: (Int) -> Unit,
    onVisibleCloudRangeChange: (Long, Long) -> Unit
) {
    // 图库主体状态：用于空态/加载态/内容态的平滑过渡。
    val contentState = when {
        state.loading && entries.isEmpty() -> GalleryContentState.Loading
        !state.loading && entries.isEmpty() -> GalleryContentState.Empty
        else -> GalleryContentState.Content
    }

    val swipeState = rememberSwipeRefreshState(isRefreshing = state.pullRefreshing)
    val scope = rememberCoroutineScope()
    var quickJumpJob by remember { mutableStateOf<Job?>(null) }
    var hideScrubberJob by remember { mutableStateOf<Job?>(null) }
    var showQuickScrubber by remember { mutableStateOf(false) }
    var scrubberDragging by remember { mutableStateOf(false) }
    // 最近一次已上报的可见云端索引区间，用于抑制小幅抖动回调。
    var lastDispatchedCloudRange by remember { mutableStateOf<LongRange?>(null) }
    // 日期时间轴：基于“本地+云端按天索引”建立，按日期等距映射。
    val timelineIndex = remember(entries) {
        buildTimelineIndexFromEntries(entries)
    }
    val currentVisibleDayKey by remember(entries, gridState) {
        derivedStateOf {
            resolveCurrentVisibleDayKey(entries, gridState)
        }
    }
    val passiveScrubberRatio by remember(
        currentVisibleDayKey,
        timelineIndex,
        state.timelineSeeking,
        state.timelineSeekTargetDay
    ) {
        derivedStateOf {
            when {
                timelineIndex == null -> 0f
                state.timelineSeeking && !state.timelineSeekTargetDay.isNullOrBlank() -> {
                    timelineIndex.ratioForDayKey(state.timelineSeekTargetDay)
                }
                else -> timelineIndex.ratioForDayKey(currentVisibleDayKey)
            }
        }
    }
    // 仅在列表顶部允许下拉刷新，避免中段刷新引入大范围重排。
    val galleryAtTop by remember(gridState, entries) {
        derivedStateOf {
            entries.isEmpty() || (
                gridState.firstVisibleItemIndex == 0 &&
                    gridState.firstVisibleItemScrollOffset == 0
                )
        }
    }

    fun showScrubberTemporarily() {
        if (timelineIndex == null || timelineIndex.totalDays <= 0) return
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

    LaunchedEffect(gridState, timelineIndex?.totalDays) {
        if (timelineIndex == null || timelineIndex.totalDays <= 0) return@LaunchedEffect
        snapshotFlow {
            gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset
        }
            .drop(1)
            .distinctUntilChanged()
            .collect {
                showScrubberTemporarily()
            }
    }

    // 仅在停止滚动后再上报可见区（防抖），避免滑动过程持续触发 photos-window 请求。
    LaunchedEffect(entries, gridState) {
        snapshotFlow {
            gridState.isScrollInProgress to resolveVisibleCloudIndexRange(entries, gridState)
        }
            .filter { pair -> !pair.first && pair.second != null }
            .map { pair -> pair.second!! }
            .distinctUntilChanged()
            .collectLatest { range ->
                delay(VisibleRangeDispatchDebounceMs)
                if (range != lastDispatchedCloudRange) {
                    onVisibleCloudRangeChange(range.first, range.last)
                    lastDispatchedCloudRange = range
                }
            }
    }

    SwipeRefresh(
        modifier = Modifier
            .fillMaxSize()
            .padding(paddingValues),
        state = swipeState,
        onRefresh = {
            if (galleryAtTop) {
                onPullRefresh()
            }
        },
        swipeEnabled = galleryAtTop,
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
                            columnCount = galleryColumnCount,
                            onColumnCountChange = onGalleryColumnCountChange,
                            loadingMore = state.loadingMore,
                            hasMore = state.hasMore,
                            adminToken = state.authToken,
                            isScrolling = gridState.isScrollInProgress,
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

            if (timelineIndex != null && timelineIndex.totalDays > 0 && showQuickScrubber) {
                DateQuickScrubber(
                    timelineIndex = timelineIndex,
                    currentRatio = passiveScrubberRatio,
                    labelForIndex = { index ->
                        buildScrubberBubbleLabel(timelineIndex.dayForIndex(index).orEmpty())
                    },
                    onSeekIndex = { targetIndex ->
                        val targetDay = timelineIndex.dayForIndex(targetIndex) ?: return@DateQuickScrubber
                        val targetEntryIndex = entries.indexOfFirst { entry ->
                            when (entry) {
                                is WallPhoto -> groupKey(entry.photo.modifiedTs, GroupMode.DAY) == targetDay
                                is WallPlaceholder -> entry.dayKey == targetDay
                                else -> false
                            }
                        }
                        quickJumpJob?.cancel()
                        quickJumpJob = scope.launch {
                            if (targetEntryIndex >= 0) {
                                gridState.scrollToItem(targetEntryIndex)
                            }
                            onSeekDay(targetDay)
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
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.86f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = state.message,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchTabContent(
    state: com.example.photoapp.ui.PhotoUiState,
    gridState: LazyGridState,
    paddingValues: PaddingValues,
    onKeywordChange: (String) -> Unit,
    onAddTag: (String) -> Unit,
    onRemoveTag: (String) -> Unit,
    onClearTags: () -> Unit,
    onSourceFilterChange: (TagSourceFilter) -> Unit,
    onPhotoClick: (String, Rect?) -> Unit
) {
    val emptySubtitle = remember(state.searchMessage) {
        if (state.searchMessage.isNotBlank()) state.searchMessage else "添加标签后开始搜索"
    }
    // 搜索区：输入关键词 -> 选择标签 -> 自动触发查询。
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(paddingValues)
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = state.searchKeyword,
                onValueChange = onKeywordChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("标签搜索") },
                placeholder = { Text("输入标签后点右侧放大镜添加") },
                trailingIcon = {
                    IconButton(
                        onClick = { onAddTag(state.searchKeyword) }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "添加标签"
                        )
                    }
                }
            )

            TagSourceSegment(
                currentFilter = state.searchTagSourceFilter,
                onFilterChange = onSourceFilterChange
            )

            if (state.searchSelectedTags.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(state.searchSelectedTags, key = { tag -> "selected-$tag" }) { tag ->
                        InputChip(
                            selected = true,
                            onClick = { onRemoveTag(tag) },
                            label = { Text(tag, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            trailingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "移除标签",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        )
                    }
                }
            }

            if (state.searchTagSuggestions.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(
                        state.searchTagSuggestions,
                        key = { item -> "suggest-${item.id}" }
                    ) { tag ->
                        AssistChip(
                            onClick = { onAddTag(tag.name) },
                            label = {
                                val sourceLabel = if (tag.source == "location") "地名" else "手动"
                                Text("${tag.name} · $sourceLabel")
                            }
                        )
                    }
                }
            }

            if (state.searchSelectedTags.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    ActionButton(
                        text = "清空标签",
                        onClick = onClearTags
                    )
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            SearchResultGrid(
                state = state,
                gridState = gridState,
                onPhotoClick = onPhotoClick,
                modifier = Modifier.fillMaxSize()
            )
            if (state.searchLoading && state.searchResults.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.86f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = "搜索中...",
                            color = MaterialTheme.colorScheme.inverseOnSurface,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            if (!state.searchLoading && state.searchResults.isEmpty()) {
                EmptyState(
                    title = "暂无搜索结果",
                    subtitle = emptySubtitle,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun SearchResultGrid(
    state: com.example.photoapp.ui.PhotoUiState,
    gridState: LazyGridState,
    onPhotoClick: (String, Rect?) -> Unit,
    modifier: Modifier = Modifier
) {
    if (state.searchLoading && state.searchResults.isEmpty()) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            LoadingIndicator(visible = true)
        }
        return
    }
    if (state.searchResults.isEmpty()) {
        return
    }
    // 结果网格复用图库单元，保持视频角标/时长/点击预览行为一致。
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        state = gridState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        state.searchResults.forEach { photo ->
            item(key = "search-photo-${photo.uid}") {
                GalleryPhotoCell(
                    photo = photo,
                    adminToken = state.authToken,
                    isScrolling = gridState.isScrollInProgress,
                    onClick = { bounds -> onPhotoClick(photo.uid, bounds) }
                )
            }
        }
    }
}

@Composable
private fun TagSourceSegment(
    currentFilter: TagSourceFilter,
    onFilterChange: (TagSourceFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    val segmentBackground = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)
    val selectedBackground = MaterialTheme.colorScheme.surface
    val textColor = MaterialTheme.colorScheme.onSurface
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = segmentBackground
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SegmentButton(
                text = TagSourceFilter.ALL.label,
                selected = currentFilter == TagSourceFilter.ALL,
                selectedColor = selectedBackground,
                textColor = textColor,
                onClick = { onFilterChange(TagSourceFilter.ALL) }
            )
            SegmentButton(
                text = TagSourceFilter.MANUAL.label,
                selected = currentFilter == TagSourceFilter.MANUAL,
                selectedColor = selectedBackground,
                textColor = textColor,
                onClick = { onFilterChange(TagSourceFilter.MANUAL) }
            )
            SegmentButton(
                text = TagSourceFilter.LOCATION.label,
                selected = currentFilter == TagSourceFilter.LOCATION,
                selectedColor = selectedBackground,
                textColor = textColor,
                onClick = { onFilterChange(TagSourceFilter.LOCATION) }
            )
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
    onPhotoClick: (String, Rect?) -> Unit,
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
                                        isScrolling = gridState.isScrollInProgress,
                                        onClick = { bounds -> onPhotoClick(photo.uid, bounds) }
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
                    color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.86f),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        text = state.message,
                        color = MaterialTheme.colorScheme.inverseOnSurface,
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
    columnCount: Int,
    onColumnCountChange: (Int) -> Unit,
    loadingMore: Boolean,
    hasMore: Boolean,
    adminToken: String?,
    isScrolling: Boolean,
    onPhotoClick: (String, Rect?) -> Unit
) {
    // 双指缩放控制列数：张开 -> 列数减 1（更大图），捏合 -> 列数加 1（更多图）。
    val pinchModifier = Modifier.pointerInput(columnCount) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var lastDistance: Float? = null
            var scaleAccumulator = 1f

            while (true) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break

                if (pressed.size >= 2) {
                    val first = pressed[0].position
                    val second = pressed[1].position
                    val distance = (second - first).getDistance()

                    val last = lastDistance
                    if (last != null && last > 0.5f && distance > 0.5f) {
                        val scale = distance / last
                        scaleAccumulator *= scale
                        if (scaleAccumulator > 1f + GalleryPinchTriggerRatio) {
                            onColumnCountChange(columnCount - 1)
                            scaleAccumulator = 1f
                        } else if (scaleAccumulator < 1f - GalleryPinchTriggerRatio) {
                            onColumnCountChange(columnCount + 1)
                            scaleAccumulator = 1f
                        }
                    }
                    lastDistance = distance
                    // 仅在双指时消费事件，避免影响单指滚动。
                    pressed.forEach { change ->
                        if (change.positionChange() != Offset.Zero) {
                            change.consume()
                        }
                    }
                } else {
                    lastDistance = null
                    scaleAccumulator = 1f
                }
            }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(columnCount.coerceIn(GalleryMinColumns, GalleryMaxColumns)),
        state = gridState,
        modifier = Modifier
            .fillMaxSize()
            .then(pinchModifier),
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
                            isScrolling = isScrolling,
                            onClick = { bounds -> onPhotoClick(entry.photo.uid, bounds) }
                        )
                    }
                }

                is WallPlaceholder -> {
                    item(key = entry.key) {
                        GalleryPlaceholderCell()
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
private fun GalleryPlaceholderCell() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            // 占位格也保持正方形，避免与真实缩略图尺寸不一致。
            .aspectRatio(1f)
            // 与照片墙背景一致，让占位尽量“隐形”。
            .background(MaterialTheme.colorScheme.background, RoundedCornerShape(2.dp))
    )
}

@Composable
private fun GroupHeaderText(title: String) {
    Text(
        text = title,
        color = MaterialTheme.colorScheme.onBackground,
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
    timelineIndex: ContinuousDayTimelineIndex,
    currentRatio: Float,
    labelForIndex: (Int) -> String,
    onSeekIndex: (Int) -> Unit,
    onInteract: () -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    if (timelineIndex.totalDays <= 0) return

    val safeCurrentRatio = currentRatio.coerceIn(0f, 1f)
    var railHeightPx by remember { mutableStateOf(1f) }
    var dragging by remember { mutableStateOf(false) }
    var previewRatio by remember { mutableStateOf(safeCurrentRatio) }
    val density = LocalDensity.current
    val trackTouchWidth = 44.dp
    val handleWidth = 36.dp
    val handleHeight = 52.dp
    val blueStripWidth = 3.dp
    val blueStripHeight = 58.dp
    val handleHeightPx = with(density) { handleHeight.toPx() }
    val blueStripHeightPx = with(density) { blueStripHeight.toPx() }
    val handleHitSlopPx = with(density) { 14.dp.toPx() } // 把手额外命中范围，便于单手抓取

    LaunchedEffect(safeCurrentRatio, dragging) {
        if (!dragging) {
            previewRatio = safeCurrentRatio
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
        val total = timelineIndex.totalDays
        if (total <= 1) return 0
        // 顶部 ratio=0 => index=0（最新）；底部 ratio=1 => index=total-1（最旧）。
        return (ratio.coerceIn(0f, 1f) * (total - 1).toFloat()).roundToInt().coerceIn(0, total - 1)
    }

    fun commitSeek(ratio: Float) {
        previewRatio = ratio
        onSeekIndex(indexForRatio(ratio))
    }

    val activeRatioTarget = if (dragging) previewRatio else safeCurrentRatio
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
                .pointerInput(timelineIndex.totalDays) {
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

private fun isValidLaunchBounds(bounds: Rect?): Boolean {
    return bounds != null && bounds.width > 1f && bounds.height > 1f
}

@Composable
private fun GalleryPhotoCell(
    photo: UnifiedPhotoItem,
    adminToken: String?,
    isScrolling: Boolean = false,
    onClick: (Rect?) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    // 云端缩略图基线尺寸：控制网络与解码压力。
    val cloudThumbSizePx = with(density) { 118.dp.roundToPx() }
    // 本地缩略图按格子尺寸动态取样，不再受固定 118dp 限制。
    var measuredCellMaxEdgePx by remember { mutableIntStateOf(1) }
    val localThumbSizePx = (measuredCellMaxEdgePx * LocalThumbOversampleFactor)
        .roundToInt()
        .coerceAtLeast(1)
    val localUri = photo.localUri
    val isVideo = isVideoMedia(photo.mediaType)
    val localAspectRatio = if ((photo.width ?: 0) > 0 && (photo.height ?: 0) > 0) {
        photo.width!!.toFloat() / photo.height!!.toFloat()
    } else {
        null
    }
    val cloudModelData = photo.cloudPath?.let { path ->
        ApiConfig.buildPreviewUrl(path = path, size = "thumb", token = adminToken)
    }
    // 4b: 仅保存 LayoutCoordinates 引用，不在每帧更新 state。
    var cellCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // 云端缩略图请求状态：用于驱动重试。
    var cloudRetryToken by remember(photo.uid) { mutableIntStateOf(0) }
    // 滚动中遇到瞬态错误时，延迟到停滚后再补重试，避免滚动期放大无效请求。
    var pendingTransientRetry by remember(photo.uid) { mutableStateOf(false) }
    // 网络门控：滚动中禁网，停滚后延迟恢复；缓存路径始终可用。
    var allowNetworkFetch by remember(photo.uid) { mutableStateOf(!isScrolling) }
    LaunchedEffect(isScrolling, photo.uid) {
        if (isScrolling) {
            allowNetworkFetch = false
        } else {
            delay(ThumbNetworkResumeDelayMs)
            allowNetworkFetch = true
        }
    }
    LaunchedEffect(allowNetworkFetch, photo.uid, localUri, cloudRetryToken, pendingTransientRetry) {
        if (!localUri.isNullOrBlank()) return@LaunchedEffect
        if (!allowNetworkFetch) return@LaunchedEffect
        if (pendingTransientRetry && cloudRetryToken < 2) {
            delay(200)
            if (pendingTransientRetry && cloudRetryToken < 2) {
                pendingTransientRetry = false
                cloudRetryToken += 1
            }
        }
    }
    // 4a: 统一内存缓存 key，与 PhotoViewer 共享（格式: "thumb:$sizePx:$model"）。
    val thumbCacheKey = remember(cloudModelData, cloudThumbSizePx) {
        cloudModelData?.let { "thumb:$cloudThumbSizePx:$it" }
    }
    // 正常云端请求：允许磁盘/网络，停滚后使用。
    val cloudThumbRequest = remember(
        context,
        cloudModelData,
        cloudRetryToken,
        allowNetworkFetch,
        cloudThumbSizePx,
        thumbCacheKey
    ) {
        ImageRequest.Builder(context)
            .data(cloudModelData)
            // 用参数驱动重试请求，避免同模型下不触发重拉。
            .setParameter("retry_token", cloudRetryToken)
            .crossfade(180)
            .allowHardware(true)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .size(cloudThumbSizePx, cloudThumbSizePx)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .networkCachePolicy(
                if (allowNetworkFetch) CachePolicy.ENABLED else CachePolicy.DISABLED
            )
            .apply {
                if (thumbCacheKey != null) {
                    memoryCacheKey(thumbCacheKey)
                }
            }
            .build()
    }
    // 滚动中/网络门控阶段：仅允许命中内存缓存，不触发磁盘/网络读取。
    val cloudMemoryOnlyRequest = remember(
        context,
        cloudModelData,
        cloudThumbSizePx,
        thumbCacheKey
    ) {
        ImageRequest.Builder(context)
            .data(cloudModelData)
            .crossfade(0)
            .allowHardware(true)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .size(cloudThumbSizePx, cloudThumbSizePx)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .networkCachePolicy(CachePolicy.DISABLED)
            .apply {
                if (thumbCacheKey != null) {
                    memoryCacheKey(thumbCacheKey)
                }
            }
            .build()
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            // 缩略图无论列数多少都保持 1:1。
            .aspectRatio(1f)
            .onGloballyPositioned { coordinates ->
                cellCoordinates = coordinates
                val edge = max(coordinates.size.width, coordinates.size.height)
                    .coerceAtLeast(1)
                if (edge != measuredCellMaxEdgePx) {
                    measuredCellMaxEdgePx = edge
                }
            }
            .clickable {
                // 4b: 点击时直接使用 positionInWindow + size 生成起点矩形，确保与缩略图真实尺寸一致。
                val bounds = cellCoordinates
                    ?.takeIf { it.isAttached }
                    ?.let { coords ->
                        val position = coords.positionInWindow()
                        Rect(
                            left = position.x,
                            top = position.y,
                            right = position.x + coords.size.width.toFloat(),
                            bottom = position.y + coords.size.height.toFloat()
                        )
                    }
                onClick(bounds)
            },
        shape = RoundedCornerShape(2.dp),
        // 与照片墙背景一致，避免占位色块突兀。
        color = MaterialTheme.colorScheme.background
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (!localUri.isNullOrBlank()) {
                LocalThumbnailImage(
                    context = context,
                    localUri = localUri,
                    thumbSizePx = localThumbSizePx,
                    aspectRatio = localAspectRatio,
                    contentDescription = photo.fileName,
                    isScrolling = isScrolling
                )
            } else {
                if (isScrolling || !allowNetworkFetch) {
                    // 滚动中只尝试内存命中，未命中直接保持占位，不做失败日志/重试。
                    AsyncImage(
                        model = cloudMemoryOnlyRequest,
                        contentDescription = photo.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onLoading = { pendingTransientRetry = false },
                        onSuccess = { pendingTransientRetry = false },
                        onError = { pendingTransientRetry = false }
                    )
                } else {
                    AsyncImage(
                        model = cloudThumbRequest,
                        contentDescription = photo.fileName,
                        // 照片墙保持裁切填充，维持网格观感。
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onLoading = {
                            pendingTransientRetry = false
                        },
                        onSuccess = {
                            pendingTransientRetry = false
                        },
                        onError = { state ->
                            val throwable = state.result.throwable
                            val transientError = isTransientThumbError(throwable)
                            var scheduledRetry = false
                            pendingTransientRetry = false
                            if (transientError && cloudRetryToken < 2) {
                                cloudRetryToken += 1
                                scheduledRetry = true
                            }
                            // 输出到 logcat，便于定位具体失败原因。
                            logThumbError(
                                throwable = throwable,
                                photoUid = photo.uid,
                                cloudPath = photo.cloudPath,
                                retry = cloudRetryToken,
                                isScrolling = false,
                                transient = transientError,
                                scheduledRetry = scheduledRetry
                            )
                        }
                    )
                }
            }
            SyncStatusBadge(
                status = photo.syncStatus,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
            )
            if (isVideo) {
                VideoTypeBadge(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                )
                VideoDurationBadge(
                    durationMs = photo.durationMs,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                )
            }
        }
    }
}

/**
 * 是否属于可重试的瞬态缩略图错误（常见于快速滑动触发取消）。
 */
private fun isTransientThumbError(throwable: Throwable?): Boolean {
    val root = throwable?.let { rootCause(it) }
    val rootMessage = root?.message?.lowercase(Locale.ROOT).orEmpty()
    val message = throwable?.message?.lowercase(Locale.ROOT).orEmpty()
    return message.contains("interrupted") ||
        message.contains("canceled") ||
        message.contains("cancelled") ||
        message.contains("network request failed") ||
        (root is IllegalStateException && (
            rootMessage.contains("closed") || rootMessage.contains("cancel")
            )) ||
        message.contains("timeout")
}

private fun rootCause(throwable: Throwable): Throwable {
    var current: Throwable = throwable
    var guard = 0
    while (current.cause != null && current.cause !== current && guard < 10) {
        current = current.cause!!
        guard += 1
    }
    return current
}

/**
 * 缩略图失败日志：包含异常链，便于从 logcat 直接定位。
 */
private fun logThumbError(
    throwable: Throwable?,
    photoUid: String,
    cloudPath: String?,
    retry: Int,
    isScrolling: Boolean,
    transient: Boolean,
    scheduledRetry: Boolean
) {
    if (throwable == null) {
        Log.e(
            ThumbLogTag,
            "thumb load failed: uid=$photoUid retry=$retry scrolling=$isScrolling transient=$transient scheduledRetry=$scheduledRetry cause=<null>"
        )
        return
    }
    val chain = buildString {
        var current: Throwable? = throwable
        var index = 0
        while (current != null && index < 10) {
            if (index > 0) append(" <- ")
            append(current.javaClass.simpleName)
            val msg = current.message.orEmpty().trim()
            if (msg.isNotBlank()) {
                append(": ")
                append(msg)
            }
            current = current.cause
            index += 1
        }
    }
    Log.e(
        ThumbLogTag,
        "thumb load failed: uid=$photoUid retry=$retry scrolling=$isScrolling transient=$transient scheduledRetry=$scheduledRetry path=${cloudPath.orEmpty()} chain=$chain",
        throwable
    )
}

@Composable
private fun LocalThumbnailImage(
    context: android.content.Context,
    localUri: String,
    thumbSizePx: Int,
    aspectRatio: Float? = null,
    contentDescription: String,
    isScrolling: Boolean = false
) {
    val requestSize = remember(thumbSizePx, aspectRatio) {
        buildLocalThumbRequestSize(thumbSizePx, aspectRatio)
    }
    val cacheKey = remember(localUri, requestSize) {
        "$localUri@${requestSize.widthPx}x${requestSize.heightPx}"
    }
    var bitmap by remember(cacheKey) { mutableStateOf(LocalThumbCache.get(cacheKey)) }
    var fallbackToAsyncImage by remember(cacheKey) { mutableStateOf(false) }
    val uri = remember(localUri) { runCatching { Uri.parse(localUri) }.getOrNull() }
    // 滚动中不做淡入，避免快速滑动时闪烁。
    val bitmapAlpha by animateFloatAsState(
        targetValue = if (bitmap != null || isScrolling) 1f else 0f,
        animationSpec = if (isScrolling) tween(durationMillis = 0) else tween(durationMillis = 160),
        label = "local_thumb_alpha"
    )

    LaunchedEffect(cacheKey, uri) {
        if (bitmap != null || fallbackToAsyncImage) return@LaunchedEffect
        val loaded = loadLocalThumbnailBitmap(
            context = context,
            uri = uri,
            requestWidthPx = requestSize.widthPx,
            requestHeightPx = requestSize.heightPx
        )
        if (loaded != null) {
            LocalThumbCache.put(cacheKey, loaded)
            bitmap = loaded
        } else {
            // 兜底：系统缩略图不可用时退回 Coil 常规加载。
            fallbackToAsyncImage = true
        }
    }

    when {
        bitmap != null -> {
            Image(
                bitmap = bitmap!!.asImageBitmap(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = bitmapAlpha }
            )
        }

        fallbackToAsyncImage -> {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(localUri)
                    .crossfade(120)
                    .allowHardware(true)
                    .precision(Precision.EXACT)
                    .scale(Scale.FILL)
                    .size(requestSize.widthPx, requestSize.heightPx)
                    .build(),
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                modifier = Modifier.fillMaxSize()
            )
        }

        else -> {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            )
        }
    }
}

private data class LocalThumbRequestSize(
    val widthPx: Int,
    val heightPx: Int
)

private fun buildLocalThumbRequestSize(
    longEdgePx: Int,
    aspectRatio: Float?
): LocalThumbRequestSize {
    val safeLongEdge = longEdgePx.coerceAtLeast(1)
    val safeAspect = aspectRatio?.takeIf { it.isFinite() && it > 0f } ?: 1f
    return if (safeAspect >= 1f) {
        LocalThumbRequestSize(
            widthPx = safeLongEdge,
            heightPx = (safeLongEdge / safeAspect).roundToInt().coerceAtLeast(1)
        )
    } else {
        LocalThumbRequestSize(
            widthPx = (safeLongEdge * safeAspect).roundToInt().coerceAtLeast(1),
            heightPx = safeLongEdge
        )
    }
}

private suspend fun loadLocalThumbnailBitmap(
    context: android.content.Context,
    uri: Uri?,
    requestWidthPx: Int,
    requestHeightPx: Int
): Bitmap? = withContext(Dispatchers.IO) {
    if (uri == null) return@withContext null
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            context.contentResolver.loadThumbnail(
                uri,
                Size(requestWidthPx.coerceAtLeast(1), requestHeightPx.coerceAtLeast(1)),
                null
            )
        } else {
            null
        }
    }.getOrNull()?.let { bitmap ->
        val minAcceptWidthPx = (requestWidthPx * LocalThumbMinAcceptRatio)
            .roundToInt()
            .coerceAtLeast(1)
        val minAcceptHeightPx = (requestHeightPx * LocalThumbMinAcceptRatio)
            .roundToInt()
            .coerceAtLeast(1)
        // 某些设备会返回固定小图，这里直接判低清并触发上层回退。
        if (bitmap.width < minAcceptWidthPx || bitmap.height < minAcceptHeightPx) {
            null
        } else {
            bitmap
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

@Composable
private fun VideoTypeBadge(
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = Color(0xCC111A24)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = "视频",
                tint = Color.White,
                modifier = Modifier.size(11.dp)
            )
            Text(
                text = "视频",
                color = Color.White,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun VideoDurationBadge(
    durationMs: Long?,
    modifier: Modifier = Modifier
) {
    val label = durationMs?.takeIf { it > 0L }?.let { formatVideoDuration(it) } ?: return
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = Color(0xCC111A24)
    ) {
        Text(
            text = label,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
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
private fun MediaFilterSegment(
    currentFilter: MediaFilter,
    onFilterChange: (MediaFilter) -> Unit,
    modifier: Modifier = Modifier
) {
    val segmentBackground = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)
    val selectedBackground = MaterialTheme.colorScheme.surface
    val textColor = MaterialTheme.colorScheme.onSurface
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = segmentBackground
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SegmentButton(
                text = "全部",
                selected = currentFilter == MediaFilter.ALL,
                selectedColor = selectedBackground,
                textColor = textColor,
                onClick = { onFilterChange(MediaFilter.ALL) }
            )
            SegmentButton(
                text = "图片",
                selected = currentFilter == MediaFilter.IMAGE,
                selectedColor = selectedBackground,
                textColor = textColor,
                onClick = { onFilterChange(MediaFilter.IMAGE) }
            )
            SegmentButton(
                text = "视频",
                selected = currentFilter == MediaFilter.VIDEO,
                selectedColor = selectedBackground,
                textColor = textColor,
                onClick = { onFilterChange(MediaFilter.VIDEO) }
            )
        }
    }
}

@Composable
private fun GroupModeSegment(
    currentMode: GroupMode,
    onModeChange: (GroupMode) -> Unit,
    modifier: Modifier = Modifier
) {
    // 分组控件跟随系统主题，避免固定深色导致文字风格割裂。
    val segmentBackground = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)
    val selectedBackground = MaterialTheme.colorScheme.surface
    val textColor = MaterialTheme.colorScheme.onSurface
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = segmentBackground
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SegmentButton(
                text = "天",
                selected = currentMode == GroupMode.DAY,
                selectedColor = selectedBackground,
                textColor = textColor,
                onClick = { onModeChange(GroupMode.DAY) }
            )
            SegmentButton(
                text = "周",
                selected = currentMode == GroupMode.WEEK,
                selectedColor = selectedBackground,
                textColor = textColor,
                onClick = { onModeChange(GroupMode.WEEK) }
            )
            SegmentButton(
                text = "月",
                selected = currentMode == GroupMode.MONTH,
                selectedColor = selectedBackground,
                textColor = textColor,
                onClick = { onModeChange(GroupMode.MONTH) }
            )
            SegmentButton(
                text = "年",
                selected = currentMode == GroupMode.YEAR,
                selectedColor = selectedBackground,
                textColor = textColor,
                onClick = { onModeChange(GroupMode.YEAR) }
            )
        }
    }
}

@Composable
private fun SegmentButton(
    text: String,
    selected: Boolean,
    selectedColor: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) selectedColor else Color.Transparent,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            color = textColor,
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
    if (!hasMore) {
        Spacer(modifier = Modifier.height(1.dp))
        return
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp),
        contentAlignment = Alignment.Center
    ) {
        AnimatedVisibility(
            visible = loading,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = Color(0xFF9EE5B0)
            )
        }
    }
}

@Composable
private fun InfinitePagingEffect(
    gridState: LazyGridState,
    entrySize: Int,
    loading: Boolean,
    loadingMore: Boolean,
    enabled: Boolean,
    hasMore: Boolean,
    onLoadMore: () -> Unit
) {
    val latestLoadMore by rememberUpdatedState(newValue = onLoadMore)
    LaunchedEffect(gridState, entrySize, loading, loadingMore, enabled, hasMore) {
        if (!enabled) return@LaunchedEffect
        fun shouldTriggerNow(lastIndex: Int): Boolean {
            return entrySize > 0 && lastIndex >= entrySize - 9
        }

        // 关键：当用户停在底部时，snapshotFlow 可能没有新滚动事件。
        // 每次 effect 重启（尤其 loadingMore true -> false）先做一次即时检查，保证能连续补页。
        val immediateLastIndex = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        if (
            shouldTriggerNow(immediateLastIndex) &&
            !loading &&
            !loadingMore &&
            hasMore
        ) {
            latestLoadMore()
        }

        snapshotFlow {
            gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        }
            .map { lastIndex ->
                shouldTriggerNow(lastIndex)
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

private data class WallPlaceholder(
    val groupKey: String,
    val dayKey: String,
    val ordinal: Int,
    val cloudGlobalIndex: Long?,
    override val key: String
) : WallEntry

private data class TimelineRange(
    val minDay: LocalDate, // 时间轴起点（含）
    val maxDay: LocalDate, // 时间轴终点（含）
    val spanDays: Long // 日期跨度（天）
)

/**
 * 照片日期时间轴索引（最新 -> 最旧）。
 *
 * 设计目标：
 * - 仅包含“有照片”的日期槽位；
 * - 滑块仅在这些日期上定位；
 * - 按日期等距映射，不按照片数量加权。
 */
private data class ContinuousDayTimelineIndex(
    val dayKeysDesc: List<String>, // 日期键（最新 -> 最旧）
    val dayIndexByKey: Map<String, Int> // day -> 日期槽位索引
) {
    val totalDays: Int
        get() = dayKeysDesc.size

    fun dayForIndex(index: Int): String? {
        if (dayKeysDesc.isEmpty()) return null
        val safe = index.coerceIn(0, dayKeysDesc.lastIndex)
        return dayKeysDesc[safe]
    }

    fun ratioForDayKey(dayKey: String?): Float {
        if (dayKeysDesc.size <= 1 || dayKey.isNullOrBlank()) return 0f
        val dayIndex = dayIndexByKey[dayKey] ?: return 0f
        return (dayIndex.toFloat() / (dayKeysDesc.size - 1).toFloat()).coerceIn(0f, 1f)
    }
}

private fun buildContinuousDayTimelineIndex(
    slots: List<UnifiedTimelineDaySlot>
): ContinuousDayTimelineIndex? {
    val nonEmptySlots = slots.filter { it.totalCount > 0 }
    if (nonEmptySlots.isEmpty()) return null
    val dayKeysDesc = nonEmptySlots.map { it.day }
    val dayIndexByKey = LinkedHashMap<String, Int>(dayKeysDesc.size)
    dayKeysDesc.forEachIndexed { index, day ->
        dayIndexByKey.putIfAbsent(day, index)
    }
    return ContinuousDayTimelineIndex(
        dayKeysDesc = dayKeysDesc,
        dayIndexByKey = dayIndexByKey
    )
}

/**
 * 基于当前墙面条目构建滑块日期索引：
 * - 全部模式：可覆盖占位日期；
 * - 图片/视频筛选：使用筛选后真实媒体日期。
 */
private fun buildTimelineIndexFromEntries(
    entries: List<WallEntry>
): ContinuousDayTimelineIndex? {
    if (entries.isEmpty()) return null
    val daySet = linkedSetOf<String>()
    entries.forEach { entry ->
        when (entry) {
            is WallPhoto -> daySet.add(groupKey(entry.photo.modifiedTs, GroupMode.DAY))
            is WallPlaceholder -> daySet.add(entry.dayKey)
            else -> Unit
        }
    }
    if (daySet.isEmpty()) return null
    val dayKeysDesc = daySet
        .filter { it.isNotBlank() }
        .distinct()
        .sortedDescending()
    if (dayKeysDesc.isEmpty()) return null
    val dayIndexByKey = LinkedHashMap<String, Int>(dayKeysDesc.size)
    dayKeysDesc.forEachIndexed { index, day ->
        dayIndexByKey.putIfAbsent(day, index)
    }
    return ContinuousDayTimelineIndex(
        dayKeysDesc = dayKeysDesc,
        dayIndexByKey = dayIndexByKey
    )
}

private fun buildWallEntries(
    photos: List<UnifiedPhotoItem>,
    mode: GroupMode,
    timelineDays: List<UnifiedTimelineDaySlot>
): List<WallEntry> {
    if (photos.isEmpty() && timelineDays.isEmpty()) return emptyList()
    if (mode == GroupMode.NONE) {
        val loadedCloudIndexByDay = linkedMapOf<String, MutableSet<Long>>()
        photos.forEach { photo ->
            if (photo.cloudPhotoId != null && photo.cloudGlobalIndex != null) {
                val dayKey = groupKey(photo.modifiedTs, GroupMode.DAY)
                loadedCloudIndexByDay.getOrPut(dayKey) { linkedSetOf() }.add(photo.cloudGlobalIndex)
            }
        }
        val placeholders = timelineDays
            .sortedByDescending { it.day }
            .flatMap { slot ->
                val cloudTotal = slot.cloudCount.coerceAtLeast(0)
                val dayStart = slot.cloudStartIndex
                if (cloudTotal <= 0 || dayStart == null) return@flatMap emptyList()
                val loadedSet = loadedCloudIndexByDay[slot.day].orEmpty()
                (0 until cloudTotal).mapNotNull { offset ->
                    val cloudIndex = dayStart + offset.toLong()
                    if (loadedSet.contains(cloudIndex)) return@mapNotNull null
                    WallPlaceholder(
                        groupKey = "all",
                        dayKey = slot.day,
                        ordinal = offset,
                        cloudGlobalIndex = cloudIndex,
                        key = "placeholder-all-${slot.day}-$offset"
                    )
                }
            }
        return photos.map { WallPhoto(it, "photo-${it.uid}") } + placeholders
    }

    val grouped = linkedMapOf<String, MutableList<UnifiedPhotoItem>>() // 分组内真实照片
    photos.forEach { photo ->
        val key = groupKey(photo.modifiedTs, mode)
        grouped.getOrPut(key) { mutableListOf() }.add(photo)
    }

    val timelineDaysByGroup = linkedMapOf<String, MutableList<UnifiedTimelineDaySlot>>() // 分组内日期槽位
    timelineDays.forEach { slot ->
        val cloudCount = slot.cloudCount.coerceAtLeast(0)
        if (cloudCount <= 0) return@forEach
        val group = groupKeyFromDay(slot.day, mode)
        timelineDaysByGroup.getOrPut(group) { mutableListOf() }.add(slot)
    }

    val loadedCloudIndexByDay = linkedMapOf<String, MutableSet<Long>>() // 每日已加载云端全局索引
    photos.forEach { photo ->
        if (photo.cloudPhotoId != null && photo.cloudGlobalIndex != null) {
            val dayKey = groupKey(photo.modifiedTs, GroupMode.DAY)
            loadedCloudIndexByDay.getOrPut(dayKey) { linkedSetOf() }.add(photo.cloudGlobalIndex)
        }
    }

    val allGroupKeys = linkedSetOf<String>()
    allGroupKeys.addAll(grouped.keys)
    allGroupKeys.addAll(timelineDaysByGroup.keys)
    if (allGroupKeys.isEmpty()) return emptyList()

    // 分组键使用 yyyy / yyyy-MM / yyyy-Wxx / yyyy-MM-dd，可按字符串降序保持“新 -> 旧”。
    val orderedGroupKeys = allGroupKeys.toList().sortedDescending()

    return orderedGroupKeys.flatMap { key ->
        val items = grouped[key].orEmpty()
        val daySlots = timelineDaysByGroup[key]
            .orEmpty()
            .sortedByDescending { it.day }

        // 占位按“天”展开，并映射云端全局索引，便于按可见区域做按需加载。
        val placeholders = mutableListOf<WallPlaceholder>()
        daySlots.forEach { slot ->
            val dayKey = slot.day
            val cloudTotal = slot.cloudCount.coerceAtLeast(0)
            val dayStart = slot.cloudStartIndex
            if (cloudTotal <= 0 || dayStart == null) return@forEach
            val loadedSet = loadedCloudIndexByDay[dayKey].orEmpty()
            repeat(cloudTotal) { idx ->
                val cloudIndex = dayStart + idx.toLong()
                if (loadedSet.contains(cloudIndex)) return@repeat
                placeholders.add(
                    WallPlaceholder(
                        groupKey = key,
                        dayKey = dayKey,
                        ordinal = idx,
                        cloudGlobalIndex = cloudIndex,
                        key = "placeholder-$key-$dayKey-$idx"
                    )
                )
            }
        }

        listOf(WallHeader(title = groupTitle(key, mode), key = "header-$key")) +
            items.map { WallPhoto(it, "photo-${it.uid}") } +
            placeholders
    }
}

private fun groupKeyFromDay(dayKey: String, mode: GroupMode): String {
    val date = parseDayKey(dayKey) ?: return dayKey
    return when (mode) {
        GroupMode.DAY -> dayKey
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
            // 按日分组标题显示完整年月日，避免跨年时歧义。
            date.format(DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE", Locale.SIMPLIFIED_CHINESE))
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
    // 占位与真实照片都映射到“天”，避免云端尚未落图时滑块锚点漂移。
    fun dayKeyOf(entry: WallEntry): String? {
        return when (entry) {
            is WallPhoto -> groupKey(entry.photo.modifiedTs, GroupMode.DAY)
            is WallPlaceholder -> entry.dayKey
            else -> null
        }
    }
    // 先用当前可见区域内“最靠上”的照片项作为锚点，避免分页加载时索引推断抖动。
    val visibleItems = gridState.layoutInfo.visibleItemsInfo
        .sortedBy { it.index }
    for (item in visibleItems) {
        if (item.index !in entries.indices) continue
        val entry = entries[item.index]
        val dayKey = dayKeyOf(entry)
        if (!dayKey.isNullOrBlank()) {
            return dayKey
        }
    }

    val safeFirstIndex = gridState.firstVisibleItemIndex.coerceIn(0, entries.lastIndex)
    // 兜底：从当前位置向上找，保持与置顶日期条一致的稳定方向。
    for (index in safeFirstIndex downTo 0) {
        val entry = entries[index]
        val dayKey = dayKeyOf(entry)
        if (!dayKey.isNullOrBlank()) {
            return dayKey
        }
    }
    // 最后再向下找，防止首屏全是分组头时拿不到日期。
    for (index in safeFirstIndex..entries.lastIndex) {
        val entry = entries[index]
        val dayKey = dayKeyOf(entry)
        if (!dayKey.isNullOrBlank()) {
            return dayKey
        }
    }
    return null
}

private fun resolveCurrentVisiblePhotoIndex(
    entries: List<WallEntry>,
    gridState: LazyGridState,
    photoIndexByMatchKey: Map<String, Int>
): Int? {
    if (entries.isEmpty() || photoIndexByMatchKey.isEmpty()) return null
    val visibleItems = gridState.layoutInfo.visibleItemsInfo.sortedBy { it.index }
    for (item in visibleItems) {
        if (item.index !in entries.indices) continue
        val entry = entries[item.index]
        if (entry is WallPhoto) {
            val photoIndex = photoIndexByMatchKey[entry.photo.matchKey]
            if (photoIndex != null) return photoIndex
        }
    }

    val safeFirstIndex = gridState.firstVisibleItemIndex.coerceIn(0, entries.lastIndex)
    for (index in safeFirstIndex downTo 0) {
        val entry = entries[index]
        if (entry is WallPhoto) {
            val photoIndex = photoIndexByMatchKey[entry.photo.matchKey]
            if (photoIndex != null) return photoIndex
        }
    }
    for (index in safeFirstIndex..entries.lastIndex) {
        val entry = entries[index]
        if (entry is WallPhoto) {
            val photoIndex = photoIndexByMatchKey[entry.photo.matchKey]
            if (photoIndex != null) return photoIndex
        }
    }
    return null
}

/**
 * 解析当前可见区域对应的云端全局索引范围（0=最新）。
 * 规则：优先使用可见项中的云端照片/占位索引；若可见区没有索引，则向邻近条目兜底查找。
 */
private fun resolveVisibleCloudIndexRange(
    entries: List<WallEntry>,
    gridState: LazyGridState
): LongRange? {
    if (entries.isEmpty()) return null
    val visible = gridState.layoutInfo.visibleItemsInfo.sortedBy { it.index }
    val visibleIndexes = visible.mapNotNull { item ->
        if (item.index !in entries.indices) return@mapNotNull null
        when (val entry = entries[item.index]) {
            is WallPhoto -> entry.photo.cloudGlobalIndex
            is WallPlaceholder -> entry.cloudGlobalIndex
            else -> null
        }
    }
    if (visibleIndexes.isNotEmpty()) {
        val min = visibleIndexes.minOrNull() ?: return null
        val max = visibleIndexes.maxOrNull() ?: return null
        return min..max
    }

    val anchor = gridState.firstVisibleItemIndex.coerceIn(0, entries.lastIndex)
    for (index in anchor downTo 0) {
        val cloudIndex = when (val entry = entries[index]) {
            is WallPhoto -> entry.photo.cloudGlobalIndex
            is WallPlaceholder -> entry.cloudGlobalIndex
            else -> null
        }
        if (cloudIndex != null) return cloudIndex..cloudIndex
    }
    for (index in anchor..entries.lastIndex) {
        val cloudIndex = when (val entry = entries[index]) {
            is WallPhoto -> entry.photo.cloudGlobalIndex
            is WallPlaceholder -> entry.cloudGlobalIndex
            else -> null
        }
        if (cloudIndex != null) return cloudIndex..cloudIndex
    }
    return null
}

private fun resolveCurrentVisiblePhotoProgress(
    entries: List<WallEntry>,
    gridState: LazyGridState,
    photoIndexByMatchKey: Map<String, Int>
): Float? {
    if (entries.isEmpty() || photoIndexByMatchKey.isEmpty()) return null
    if (!gridState.canScrollBackward) return 0f
    val maxIndex = (photoIndexByMatchKey.size - 1).coerceAtLeast(0)
    // 关键：LazyGrid 里 footer 是“额外 item”，index = entries.size。
    // 当 footer 出现在可见区域，说明列表已经到达末端附近。此时直接钉住最大进度，避免加载/布局抖动导致回弹。
    val footerIndex = entries.size
    val visibleItems = gridState.layoutInfo.visibleItemsInfo
    if (visibleItems.any { it.index == footerIndex }) return maxIndex.toFloat()
    if (!gridState.canScrollForward) return maxIndex.toFloat()

    data class VisiblePhotoAnchor(
        val photoIndex: Int,
        val offsetY: Int,
        val height: Int
    )

    val anchors = visibleItems
        .sortedWith(compareBy({ it.offset.y }, { it.index }))
        .mapNotNull { item ->
            if (item.index !in entries.indices) return@mapNotNull null
            val entry = entries[item.index]
            if (entry !is WallPhoto) return@mapNotNull null
            val photoIndex = photoIndexByMatchKey[entry.photo.matchKey] ?: return@mapNotNull null
            VisiblePhotoAnchor(
                photoIndex = photoIndex,
                offsetY = item.offset.y,
                height = item.size.height.coerceAtLeast(1)
            )
        }
    if (anchors.isEmpty()) {
        return resolveCurrentVisiblePhotoIndex(entries, gridState, photoIndexByMatchKey)?.toFloat()
    }

    val first = anchors.first()
    val second = anchors.firstOrNull { it.photoIndex > first.photoIndex }
    val rowProgress = (-first.offsetY.toFloat() / first.height.toFloat()).coerceIn(0f, 1f)
    val endIndex = second?.photoIndex ?: first.photoIndex
    return first.photoIndex.toFloat() + (endIndex - first.photoIndex).toFloat() * rowProgress
}

private fun buildScrubberBubbleLabel(dayKey: String): String {
    if (dayKey.isBlank()) return "未知日期"
    val day = parseDayKey(dayKey) ?: return dayKey
    return day.format(DateTimeFormatter.ofPattern("yyyy年M月d日 EEEE", Locale.SIMPLIFIED_CHINESE))
}

private fun filterPhotosByMedia(
    photos: List<UnifiedPhotoItem>,
    filter: MediaFilter
): List<UnifiedPhotoItem> {
    return when (filter) {
        MediaFilter.ALL -> photos
        MediaFilter.IMAGE -> photos.filter { !isVideoMedia(it.mediaType) }
        MediaFilter.VIDEO -> photos.filter { isVideoMedia(it.mediaType) }
    }
}

private fun isVideoMedia(mediaType: String?): Boolean {
    return mediaType.equals("video", ignoreCase = true)
}

private fun formatVideoDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}
