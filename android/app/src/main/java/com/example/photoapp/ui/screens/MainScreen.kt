package com.example.photoapp.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.photoapp.data.api.ApiConfig
import com.example.photoapp.data.model.PhotoItem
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
private val ToolbarBackground = Color(0xFF111A24)
private val SegmentedBackground = Color(0xCC151F2C)
private val SegmentSelected = Color(0xFF2D3A4C)
private val SegmentText = Color(0xFFD7DEE9)

/**
 * 主界面导航
 */
@Composable
fun PhotoApp(
    viewModel: PhotoViewModel = viewModel()
) {
    // 当前页面：登录、图库、扫描任务、设置
    var currentScreen by remember { mutableStateOf(Screen.Login) }

    when (currentScreen) {
        Screen.Main -> {
            ModernPhotoScreen(
                viewModel = viewModel,
                onNavigateToLogin = { currentScreen = Screen.Login },
                onNavigateToScanJobs = { currentScreen = Screen.ScanJobs },
                onNavigateToSettings = { currentScreen = Screen.Settings }
            )
        }

        Screen.Login -> {
            LoginScreen(
                viewModel = viewModel,
                onLoginSuccess = { currentScreen = Screen.Main }
            )
        }

        Screen.ScanJobs -> {
            ScanJobsScreen(
                viewModel = viewModel,
                onBack = { currentScreen = Screen.Main }
            )
        }

        Screen.Settings -> {
            SettingsScreen(
                viewModel = viewModel,
                onBack = { currentScreen = Screen.Main },
                onLogout = {
                    viewModel.logout()
                    currentScreen = Screen.Login
                }
            )
        }
    }
}

enum class Screen {
    Main, Login, ScanJobs, Settings
}

private enum class BottomTab {
    Gallery, Search, Album
}

/**
 * 图库主页面（参考 jt.png）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ModernPhotoScreen(
    viewModel: PhotoViewModel = viewModel(),
    onNavigateToLogin: () -> Unit,
    onNavigateToScanJobs: () -> Unit,
    onNavigateToSettings: () -> Unit
) {
    val state = viewModel.uiState
    LaunchedEffect(state.isLoggedIn) {
        if (!state.isLoggedIn) {
            onNavigateToLogin()
        }
    }
    if (!state.isLoggedIn) {
        return
    }

    // 网格滚动状态：用于无限加载触发
    val gridState = rememberLazyGridState()
    // 当前查看中的照片 id
    var viewerPhotoId by rememberSaveable { mutableStateOf<Long?>(null) }
    // 底部导航选中项
    var bottomTab by rememberSaveable { mutableStateOf(BottomTab.Gallery) }

    val wallEntries = remember(state.photos, state.groupMode) {
        buildWallEntries(state.photos, state.groupMode)
    }

    InfinitePagingEffect(
        gridState = gridState,
        entrySize = wallEntries.size,
        loading = state.loading,
        loadingMore = state.loadingMore,
        hasMore = state.hasMore,
        onLoadMore = { viewModel.loadNextPage() }
    )

    if (viewerPhotoId != null && state.photos.none { it.id == viewerPhotoId }) {
        viewerPhotoId = null
    }

    Scaffold(
        containerColor = GalleryBackground,
        topBar = {
            GalleryTopBar(
                onBack = onNavigateToSettings,
                onAdd = onNavigateToScanJobs,
                onCloud = onNavigateToSettings
            )
        },
        bottomBar = {
            GalleryBottomNav(
                selectedTab = bottomTab,
                onSelect = { selected ->
                    if (selected == BottomTab.Album) {
                        onNavigateToScanJobs()
                        return@GalleryBottomNav
                    }
                    bottomTab = selected
                },
                onMore = onNavigateToSettings
            )
        }
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(GalleryBackground)
        ) {
            when {
                state.loading && state.photos.isEmpty() -> {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        LoadingIndicator(visible = true)
                    }
                }

                !state.loading && state.photos.isEmpty() -> {
                    EmptyState(
                        title = "暂无照片",
                        subtitle = "点击下方按钮开始扫描",
                        modifier = Modifier.fillMaxSize(),
                        action = {
                            ActionButton(
                                text = "立即扫描",
                                onClick = { viewModel.scanDefaultDir() }
                            )
                        }
                    )
                }

                bottomTab != BottomTab.Gallery -> {
                    FeaturePlaceholder(tab = bottomTab)
                }

                else -> {
                    GalleryGrid(
                        entries = wallEntries,
                        gridState = gridState,
                        loadingMore = state.loadingMore,
                        hasMore = state.hasMore,
                        adminToken = state.authToken,
                        onPhotoClick = { photoId -> viewerPhotoId = photoId }
                    )
                }
            }

            if (bottomTab == BottomTab.Gallery) {
                GroupModeSegment(
                    currentMode = state.groupMode,
                    onModeChange = { viewModel.changeGroupMode(it) },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 72.dp)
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

    if (viewerPhotoId != null) {
        val startIndex = state.photos.indexOfFirst { it.id == viewerPhotoId }.coerceAtLeast(0)
        ImmersivePhotoViewer(
            photos = state.photos,
            startIndex = startIndex,
            onDismiss = { viewerPhotoId = null },
            adminToken = state.authToken
        )
    }
}

@Composable
private fun GalleryTopBar(
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onCloud: () -> Unit
) {
    Surface(
        color = ToolbarBackground,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircleIconButton(
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                onClick = onBack
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "图库",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.width(10.dp))
            CircleIconButton(
                icon = Icons.Default.Add,
                contentDescription = "扫描任务",
                onClick = onAdd
            )
            Spacer(modifier = Modifier.width(8.dp))
            CircleIconButton(
                icon = Icons.Default.Cloud,
                contentDescription = "设置",
                onClick = onCloud
            )
        }
    }
}

@Composable
private fun CircleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(Color(0xFF1E2A37))
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color(0xFF9EE5B0)
        )
    }
}

@Composable
private fun GalleryBottomNav(
    selectedTab: BottomTab,
    onSelect: (BottomTab) -> Unit,
    onMore: () -> Unit
) {
    Surface(
        color = ToolbarBackground,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomNavItem(
                icon = Icons.Default.Folder,
                label = "图库",
                selected = selectedTab == BottomTab.Gallery,
                onClick = { onSelect(BottomTab.Gallery) }
            )
            BottomNavItem(
                icon = Icons.Default.Search,
                label = "搜索",
                selected = selectedTab == BottomTab.Search,
                onClick = { onSelect(BottomTab.Search) }
            )
            BottomNavItem(
                icon = Icons.Default.Cloud,
                label = "相册",
                selected = selectedTab == BottomTab.Album,
                onClick = { onSelect(BottomTab.Album) }
            )
            BottomNavItem(
                icon = Icons.Default.Settings,
                label = "更多",
                selected = false,
                onClick = onMore
            )
        }
    }
}

@Composable
private fun BottomNavItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val color = if (selected) Color.White else Color(0xFF8FA0B3)
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        androidx.compose.foundation.layout.Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = color,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = label,
                color = color,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun FeaturePlaceholder(tab: BottomTab) {
    val text = when (tab) {
        BottomTab.Gallery -> ""
        BottomTab.Search -> "搜索页开发中"
        BottomTab.Album -> "相册页开发中"
    }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = Color(0xFF8FA0B3),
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
    onPhotoClick: (Long) -> Unit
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
                            onClick = { onPhotoClick(entry.photo.id) }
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
    photo: PhotoItem,
    adminToken: String?,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(118.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(2.dp),
        color = Color(0xFF111A24)
    ) {
        AsyncImage(
            model = ApiConfig.buildPreviewUrl(
                path = photo.path,
                size = "thumb",
                token = adminToken
            ),
            contentDescription = photo.fileName,
            // 使用裁切填满卡片，避免出现留白。
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    }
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
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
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
    val photo: PhotoItem,
    override val key: String
) : WallEntry

private fun buildWallEntries(photos: List<PhotoItem>, mode: GroupMode): List<WallEntry> {
    if (photos.isEmpty()) return emptyList()
    if (mode == GroupMode.NONE) {
        return photos.map { WallPhoto(it, "photo-${it.id}") }
    }

    val grouped = linkedMapOf<String, MutableList<PhotoItem>>()
    photos.forEach { photo ->
        val key = groupKey(photo.modifiedTs, mode)
        grouped.getOrPut(key) { mutableListOf() }.add(photo)
    }

    return grouped.flatMap { (key, items) ->
        listOf(WallHeader(title = groupTitle(key, mode), key = "header-$key")) +
            items.map { WallPhoto(it, "photo-${it.id}") }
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
