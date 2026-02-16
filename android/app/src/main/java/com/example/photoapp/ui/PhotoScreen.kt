package com.example.photoapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.example.photoapp.data.ApiConfig
import com.example.photoapp.data.PhotoItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

private sealed interface WallEntry {
    val key: String
}

private data class WallHeader(
    val title: String, // 分组标题
    val count: Int, // 分组照片数量
    override val key: String // 列表稳定键
) : WallEntry

private data class WallPhoto(
    val photo: PhotoItem, // 照片条目
    override val key: String // 列表稳定键
) : WallEntry

private val DAY_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
private val MONTH_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM")

@Composable
fun PhotoAppScreen(viewModel: PhotoViewModel = viewModel()) {
    val state = viewModel.uiState
    val gridState = rememberLazyGridState()
    val wallEntries = remember(state.photos, state.groupMode) {
        buildWallEntries(state.photos, state.groupMode)
    }

    var groupMenuExpanded by remember { mutableStateOf(false) }
    var serverInput by rememberSaveable(state.serverUrl) { mutableStateOf(state.serverUrl) }
    var viewerPhotoId by rememberSaveable { mutableStateOf<Long?>(null) }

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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "后端地址: ${state.serverUrl}",
            style = MaterialTheme.typography.bodySmall
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = serverInput,
                onValueChange = { serverInput = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("服务器地址") },
                placeholder = { Text("10.0.2.2:8080") }
            )
            Button(onClick = { viewModel.updateServerUrl(serverInput) }) {
                Text(text = "保存地址")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { viewModel.scanDefaultDir() }) {
                Text(text = "扫描默认目录")
            }
            OutlinedButton(onClick = { viewModel.refresh() }) {
                Text(text = "刷新")
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box {
                OutlinedButton(onClick = { groupMenuExpanded = true }) {
                    Text(text = "分组: ${state.groupMode.label}")
                }
                DropdownMenu(
                    expanded = groupMenuExpanded,
                    onDismissRequest = { groupMenuExpanded = false }
                ) {
                    GroupMode.values().forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(text = mode.label) },
                            onClick = {
                                groupMenuExpanded = false
                                viewModel.changeGroupMode(mode)
                            }
                        )
                    }
                }
            }
        }

        if (state.loading) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator()
            }
        }

        Text(
            text = state.message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary
        )

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 148.dp),
            state = gridState,
            modifier = Modifier.weight(1f),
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
                    is WallHeader -> GroupHeader(entry = entry)
                    is WallPhoto -> PhotoWallCard(
                        item = entry.photo,
                        onClick = { viewerPhotoId = entry.photo.id }
                    )
                }
            }

            item(span = { GridItemSpan(maxLineSpan) }) {
                val footerText = when {
                    state.loadingMore -> "正在加载更多..."
                    state.hasMore -> "继续下滑加载更多"
                    else -> "已加载全部"
                }
                Text(
                    text = footerText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp)
                )
            }
        }
    }

    if (viewerPhotoId != null) {
        PhotoViewerDialog(
            photos = state.photos,
            startPhotoId = viewerPhotoId!!,
            onDismiss = { viewerPhotoId = null }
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
                val trigger = entrySize > 0 && lastIndex >= entrySize - 8
                trigger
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
private fun GroupHeader(entry: WallHeader) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 2.dp,
        shape = MaterialTheme.shapes.medium
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                text = "${entry.count} 张",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

@Composable
private fun PhotoWallCard(item: PhotoItem, onClick: () -> Unit) {
    val aspectRatio = remember(item.id) {
        when (((item.id % 5) + 5) % 5) {
            0L -> 1.00f
            1L -> 0.78f
            2L -> 1.30f
            3L -> 0.90f
            else -> 1.48f
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 2.dp
    ) {
        Box {
            AsyncImage(
                model = ApiConfig.rawPhotoUrl(item.path),
                contentDescription = item.file_name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspectRatio)
                    .graphicsLayer { clip = true }
            )

            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.14f))
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.38f))
                    .padding(8.dp)
                    .align(Alignment.BottomStart)
            ) {
                Text(
                    text = item.file_name,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatTimestamp(item.modified_ts),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFDBEAFE)
                )
            }
        }
    }
}

@Composable
private fun PhotoViewerDialog(
    photos: List<PhotoItem>,
    startPhotoId: Long,
    onDismiss: () -> Unit
) {
    if (photos.isEmpty()) {
        return
    }

    val startIndex = remember(photos, startPhotoId) {
        photos.indexOfFirst { it.id == startPhotoId }.let { if (it >= 0) it else 0 }
    }

    var currentIndex by remember(photos, startPhotoId) { mutableIntStateOf(startIndex) }
    var zoom by remember(currentIndex) { mutableFloatStateOf(1f) }
    var offset by remember(currentIndex) { mutableStateOf(Offset.Zero) }

    val currentPhoto = photos.getOrNull(currentIndex) ?: return

    val transformableState = rememberTransformableState { zoomChange, panChange, _ ->
        val nextZoom = (zoom * zoomChange).coerceIn(1f, 5f)
        zoom = nextZoom
        offset += panChange
    }

    fun jumpTo(delta: Int) {
        if (photos.isEmpty()) {
            return
        }
        currentIndex = (currentIndex + delta + photos.size) % photos.size
        zoom = 1f
        offset = Offset.Zero
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${currentIndex + 1}/${photos.size}  ${currentPhoto.file_name}",
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 260.dp)
                    )
                    OutlinedButton(onClick = onDismiss) {
                        Text(text = "关闭")
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black)
                ) {
                    AsyncImage(
                        model = ApiConfig.rawPhotoUrl(currentPhoto.path),
                        contentDescription = currentPhoto.file_name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                translationX = offset.x
                                translationY = offset.y
                            }
                            .transformable(state = transformableState)
                            .pointerInput(currentPhoto.id) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        if (zoom > 1.05f) {
                                            zoom = 1f
                                            offset = Offset.Zero
                                        } else {
                                            zoom = 2f
                                        }
                                    }
                                )
                            }
                    )

                    OutlinedButton(
                        onClick = { jumpTo(-1) },
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .padding(start = 10.dp)
                    ) {
                        Text(text = "上一张")
                    }

                    OutlinedButton(
                        onClick = { jumpTo(1) },
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 10.dp)
                    ) {
                        Text(text = "下一张")
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = { zoom = (zoom / 1.2f).coerceAtLeast(1f) }) {
                        Text(text = "缩小")
                    }
                    OutlinedButton(onClick = { zoom = (zoom * 1.2f).coerceAtMost(5f) }) {
                        Text(text = "放大")
                    }
                    OutlinedButton(onClick = {
                        zoom = 1f
                        offset = Offset.Zero
                    }) {
                        Text(text = "重置")
                    }
                    Text(
                        text = "x${"%.2f".format(zoom)}",
                        color = Color.White,
                        modifier = Modifier.align(Alignment.CenterVertically)
                    )
                }
            }
        }
    }
}

private fun buildWallEntries(photos: List<PhotoItem>, mode: GroupMode): List<WallEntry> {
    if (photos.isEmpty()) {
        return emptyList()
    }

    if (mode == GroupMode.NONE) {
        return photos.map { item ->
            WallPhoto(photo = item, key = "photo-${item.id}")
        }
    }

    val grouped = linkedMapOf<String, MutableList<PhotoItem>>()
    photos.forEach { item ->
        val groupKey = buildGroupKey(item.modified_ts, mode)
        grouped.getOrPut(groupKey) { mutableListOf() }.add(item)
    }

    val entries = mutableListOf<WallEntry>()
    grouped.forEach { (groupKey, groupItems) ->
        entries += WallHeader(
            key = "header-$groupKey",
            title = buildGroupTitle(groupKey, mode),
            count = groupItems.size
        )
        groupItems.forEach { item ->
            entries += WallPhoto(photo = item, key = "photo-${item.id}")
        }
    }

    return entries
}

private fun buildGroupKey(tsSec: Long, mode: GroupMode): String {
    val date = Instant.ofEpochSecond(tsSec).atZone(ZoneId.systemDefault()).toLocalDate()
    return when (mode) {
        GroupMode.DAY -> date.format(DAY_FORMATTER)
        GroupMode.WEEK -> {
            val weekFields = WeekFields.ISO
            val weekYear = date.get(weekFields.weekBasedYear())
            val weekNumber = date.get(weekFields.weekOfWeekBasedYear())
            "$weekYear-W${weekNumber.toString().padStart(2, '0')}"
        }
        GroupMode.MONTH -> date.format(MONTH_FORMATTER)
        GroupMode.YEAR -> date.year.toString()
        GroupMode.NONE -> "all"
    }
}

private fun buildGroupTitle(groupKey: String, mode: GroupMode): String {
    return when (mode) {
        GroupMode.DAY -> "$groupKey"
        GroupMode.WEEK -> {
            val year = groupKey.substringBefore("-W")
            val week = groupKey.substringAfter("-W")
            "$year 年第 $week 周"
        }
        GroupMode.MONTH -> "$groupKey"
        GroupMode.YEAR -> "$groupKey 年"
        GroupMode.NONE -> "全部照片"
    }
}

private fun formatTimestamp(tsSec: Long): String {
    val dateTime = Instant.ofEpochSecond(tsSec).atZone(ZoneId.systemDefault()).toLocalDateTime()
    return dateTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
}
