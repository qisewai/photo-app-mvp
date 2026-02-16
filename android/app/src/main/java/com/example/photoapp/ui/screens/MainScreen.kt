package com.example.photoapp.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.photoapp.data.PhotoItem
import com.example.photoapp.ui.GroupMode
import com.example.photoapp.ui.PhotoViewModel
import com.example.photoapp.ui.components.ActionButton
import com.example.photoapp.ui.components.CompactPhotoCard
import com.example.photoapp.ui.components.EmptyState
import com.example.photoapp.ui.components.GroupModeChip
import com.example.photoapp.ui.components.ImmersivePhotoViewer
import com.example.photoapp.ui.components.LoadingIndicator
import com.example.photoapp.ui.components.PhotoGroupHeader
import com.example.photoapp.ui.components.SecondaryButton
import com.example.photoapp.ui.components.StatChip
import com.example.photoapp.ui.components.StatusDot
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * 现代化主屏幕
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ModernPhotoScreen(
    viewModel: PhotoViewModel = viewModel()
) {
    val state = viewModel.uiState
    val gridState = rememberLazyGridState()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    
    var showSettings by remember { mutableStateOf(false) }
    var viewerPhotoId by rememberSaveable { mutableStateOf<Long?>(null) }
    var serverInput by rememberSaveable(state.serverUrl) { mutableStateOf(state.serverUrl) }

    // 瀑布流布局数据
    val wallEntries = remember(state.photos, state.groupMode) {
        buildWallEntries(state.photos, state.groupMode)
    }

    // 无限分页效果
    InfinitePagingEffect(
        gridState = gridState,
        entrySize = wallEntries.size,
        loading = state.loading,
        loadingMore = state.loadingMore,
        hasMore = state.hasMore,
        onLoadMore = { viewModel.loadNextPage() }
    )

    // 隐藏已删除照片的查看器
    if (viewerPhotoId != null && state.photos.none { it.id == viewerPhotoId }) {
        viewerPhotoId = null
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "照片库",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        StatusDot(isOnline = state.photos.isNotEmpty() || !state.loading)
                    }
                },
                actions = {
                    IconButton(onClick = { showSettings = !showSettings }) {
                        Icon(
                            imageVector = if (showSettings) Icons.Filled.Settings else Icons.Outlined.Settings,
                            contentDescription = "设置"
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.topAppBarColors(
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
                )
            )
        },
        floatingActionButton = {
            if (state.photos.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { viewModel.refresh() },
                    icon = { 
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null
                        )
                    },
                    text = { Text("刷新") },
                    shape = RoundedCornerShape(16.dp),
                    elevation = FloatingActionButtonDefaults.elevation(
                        defaultElevation = 4.dp
                    )
                )
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp)
        ) {
            // 设置面板
            AnimatedVisibility(
                visible = showSettings,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                SettingsPanel(
                    serverInput = serverInput,
                    onServerInputChange = { serverInput = it },
                    onSaveServer = { 
                        viewModel.updateServerUrl(serverInput)
                        showSettings = false
                    },
                    onScanDefault = {
                        viewModel.scanDefaultDir()
                        showSettings = false
                    },
                    modifier = Modifier.padding(bottom = 16.dp)
                )
            }

            // 统计信息
            if (state.photos.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StatChip(
                        label = "照片",
                        value = "${state.photos.size}",
                        isActive = true
                    )
                    StatChip(
                        label = "分组",
                        value = "${wallEntries.count { it is WallHeader }}"
                    )
                }
            }

            // 分组模式选择
            GroupModeSelector(
                currentMode = state.groupMode,
                onModeChange = { viewModel.changeGroupMode(it) },
                modifier = Modifier.padding(vertical = 8.dp)
            )

            // 加载状态
            if (state.loading && state.photos.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    LoadingIndicator(visible = true)
                }
            }
            // 空状态
            else if (!state.loading && state.photos.isEmpty()) {
                EmptyState(
                    title = "暂无照片",
                    subtitle = "点击下方按钮开始扫描照片",
                    modifier = Modifier.weight(1f),
                    action = {
                        ActionButton(
                            text = "扫描默认目录",
                            onClick = { viewModel.scanDefaultDir() },
                            icon = Icons.Default.Add
                        )
                    }
                )
            }
            // 照片网格
            else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 120.dp),
                    state = gridState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = wallEntries,
                        key = { it.key },
                        span = { entry ->
                            if (entry is WallHeader) {
                                GridItemSpan(maxLineSpan)
                            } else {
                                GridItemSpan(1)
                            }
                        }
                    ) { entry ->
                        when (entry) {
                            is WallHeader -> {
                                PhotoGroupHeader(
                                    title = entry.title,
                                    count = entry.count,
                                    modifier = Modifier.animateItemPlacement()
                                )
                            }
                            is WallPhoto -> {
                                CompactPhotoCard(
                                    photo = entry.photo,
                                    onClick = { viewerPhotoId = entry.photo.id },
                                    modifier = Modifier.animateItemPlacement()
                                )
                            }
                        }
                    }

                    // 底部加载提示
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        FooterIndicator(
                            loading = state.loadingMore,
                            hasMore = state.hasMore
                        )
                    }
                }
            }

            // 消息提示
            AnimatedVisibility(
                visible = state.message.isNotEmpty(),
                enter = slideInVertically { it },
                exit = slideOutVertically { it }
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = state.message,
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    // 图片查看器
    if (viewerPhotoId != null) {
        val startIndex = state.photos.indexOfFirst { it.id == viewerPhotoId }.coerceAtLeast(0)
        ImmersivePhotoViewer(
            photos = state.photos,
            startIndex = startIndex,
            onDismiss = { viewerPhotoId = null }
        )
    }
}

/**
 * 设置面板
 */
@Composable
private fun SettingsPanel(
    serverInput: String,
    onServerInputChange: (String) -> Unit,
    onSaveServer: () -> Unit,
    onScanDefault: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "服务器设置",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )

            OutlinedTextField(
                value = serverInput,
                onValueChange = onServerInputChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("服务器地址") },
                placeholder = { Text("10.0.2.2:8080") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionButton(
                    text = "保存地址",
                    onClick = onSaveServer,
                    modifier = Modifier.weight(1f)
                )
                SecondaryButton(
                    text = "扫描目录",
                    onClick = onScanDefault,
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.Refresh
                )
            }
        }
    }
}

/**
 * 分组模式选择器
 */
@Composable
private fun GroupModeSelector(
    currentMode: GroupMode,
    onModeChange: (GroupMode) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier) {
        Text(
            text = "分组方式",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            GroupModeChip(
                label = "无",
                selected = currentMode == GroupMode.NONE,
                onClick = { onModeChange(GroupMode.NONE) }
            )
            GroupModeChip(
                label = "按天",
                selected = currentMode == GroupMode.DAY,
                onClick = { onModeChange(GroupMode.DAY) }
            )
            GroupModeChip(
                label = "按周",
                selected = currentMode == GroupMode.WEEK,
                onClick = { onModeChange(GroupMode.WEEK) }
            )
            GroupModeChip(
                label = "按月",
                selected = currentMode == GroupMode.MONTH,
                onClick = { onModeChange(GroupMode.MONTH) }
            )
            GroupModeChip(
                label = "按年",
                selected = currentMode == GroupMode.YEAR,
                onClick = { onModeChange(GroupMode.YEAR) }
            )
        }
    }
}

/**
 * 底部指示器
 */
@Composable
private fun FooterIndicator(
    loading: Boolean,
    hasMore: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        when {
            loading -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.dp
                )
            }
            hasMore -> {
                Text(
                    text = "继续下滑加载更多",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            else -> {
                Text(
                    text = "已加载全部照片",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }
    }
}

/**
 * 无限分页效果
 */
@Composable
private fun InfinitePagingEffect(
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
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
                entrySize > 0 && lastIndex >= entrySize - 8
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

// 瀑布流数据结构
private sealed interface WallEntry {
    val key: String
}

private data class WallHeader(
    val title: String,
    val count: Int,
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

    val grouped = mutableMapOf<String, MutableList<PhotoItem>>()
    photos.forEach { photo ->
        val key = when (mode) {
            GroupMode.DAY -> java.time.Instant.ofEpochSecond(photo.modified_ts)
                .atZone(java.time.ZoneId.systemDefault())
                .toLocalDate()
                .toString()
            GroupMode.WEEK -> {
                val date = java.time.Instant.ofEpochSecond(photo.modified_ts)
                    .atZone(java.time.ZoneId.systemDefault())
                    .toLocalDate()
                val weekFields = java.time.temporal.WeekFields.ISO
                val year = date.get(weekFields.weekBasedYear())
                val week = date.get(weekFields.weekOfWeekBasedYear())
                "$year-W${week.toString().padStart(2, '0')}"
            }
            GroupMode.MONTH -> java.time.Instant.ofEpochSecond(photo.modified_ts)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM"))
            GroupMode.YEAR -> java.time.Instant.ofEpochSecond(photo.modified_ts)
                .atZone(java.time.ZoneId.systemDefault())
                .year.toString()
            GroupMode.NONE -> "all"
        }
        grouped.getOrPut(key) { mutableListOf() }.add(photo)
    }

    return grouped.flatMap { (key, items) ->
        val title = when (mode) {
            GroupMode.DAY -> key
            GroupMode.WEEK -> {
                val year = key.substringBefore("-W")
                val week = key.substringAfter("-W")
                "$year 年第 $week 周"
            }
            GroupMode.MONTH -> key
            GroupMode.YEAR -> "$key 年"
            GroupMode.NONE -> "全部照片"
        }
        listOf(WallHeader(title, items.size, "header-$key")) +
                items.map { WallPhoto(it, "photo-${it.id}") }
    }
}
