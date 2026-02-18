package com.example.photoapp.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.photoapp.data.api.ApiConfig
import com.example.photoapp.data.model.SyncStatus
import com.example.photoapp.data.model.UnifiedPhotoItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 沉浸式照片查看器 - 全屏体验
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImmersivePhotoViewer(
    photos: List<UnifiedPhotoItem>,
    startIndex: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    adminToken: String? = null // 管理员 token，存在时走管理员图片接口
) {
    val pagerState = rememberPagerState(
        initialPage = startIndex,
        pageCount = { photos.size }
    )
    var controlsVisible by remember { mutableStateOf(true) }
    
    // 监听页面变化重置控制栏显示
    LaunchedEffect(pagerState.currentPage) {
        controlsVisible = true
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            dismissOnBackPress = true
        )
    ) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            // 图片分页器
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                key = { photos.getOrNull(it)?.uid ?: it }
            ) { page ->
                val photo = photos[page]
                ZoomableImage(
                    photo = photo,
                    onTap = { controlsVisible = !controlsVisible },
                    adminToken = adminToken
                )
            }

            // 顶部控制栏
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn() + slideInVertically { -it },
                exit = fadeOut() + slideOutVertically { -it },
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                ViewerTopBar(
                    currentIndex = pagerState.currentPage + 1,
                    totalCount = photos.size,
                    photoName = photos.getOrNull(pagerState.currentPage)?.fileName ?: "",
                    onClose = onDismiss,
                    modifier = Modifier.statusBarsPadding()
                )
            }

            // 底部控制栏
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                ViewerBottomBar(
                    photo = photos.getOrNull(pagerState.currentPage),
                    modifier = Modifier.navigationBarsPadding()
                )
            }

            // 页码指示器
            AnimatedVisibility(
                visible = !controlsVisible && photos.size > 1,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 16.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.6f),
                    modifier = Modifier.statusBarsPadding()
                ) {
                    Text(
                        text = "${pagerState.currentPage + 1} / ${photos.size}",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

/**
 * 可缩放图片组件
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZoomableImage(
    photo: UnifiedPhotoItem,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    adminToken: String? = null // 管理员 token，存在时走管理员图片接口
) {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    // 双击动画任务，手势开始时会取消，避免状态冲突。
    var doubleTapJob by remember { mutableStateOf<Job?>(null) }

    val transformableState = rememberTransformableState { zoomChange, panChange, _ ->
        doubleTapJob?.cancel()
        val newZoom = (zoom * zoomChange).coerceIn(1f, 5f)
        zoom = newZoom
        if (zoom > 1f) {
            offset += panChange
        } else {
            offset = Offset.Zero
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(photo.uid) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        // 双击在 1x 与 2.5x 之间平滑切换。
                        val targetZoom = if (zoom > 1.05f) 1f else 2.5f
                        val startZoom = zoom
                        val startOffset = offset
                        val targetOffset = if (targetZoom <= 1f) Offset.Zero else offset
                        doubleTapJob?.cancel()
                        doubleTapJob = scope.launch {
                            animate(
                                initialValue = 0f,
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = 220,
                                    easing = FastOutSlowInEasing
                                )
                            ) { fraction, _ ->
                                zoom = lerpFloat(startZoom, targetZoom, fraction)
                                offset = Offset(
                                    x = lerpFloat(startOffset.x, targetOffset.x, fraction),
                                    y = lerpFloat(startOffset.y, targetOffset.y, fraction)
                                )
                            }
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = if (!photo.localUri.isNullOrBlank()) {
                photo.localUri
            } else if (!photo.cloudPath.isNullOrBlank()) {
                if (adminToken.isNullOrBlank()) {
                    ApiConfig.buildRawPhotoUrl(photo.cloudPath)
                } else {
                    ApiConfig.buildAdminRawPhotoUrl(photo.cloudPath, adminToken)
                }
            } else {
                null
            },
            contentDescription = photo.fileName,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = offset.x
                    translationY = offset.y
                }
                // 仅在放大状态允许拖拽图片，1x 时交给外层 pager 处理左右滑动切换。
                .transformable(
                    state = transformableState,
                    canPan = { zoom > 1f }
                )
        )

        // 缩放比例指示器
        AnimatedVisibility(
            visible = zoom > 1.1f,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.6f)
            ) {
                Text(
                    text = "${(zoom * 100).toInt()}%",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

/**
 * 顶部栏
 */
@Composable
private fun ViewerTopBar(
    currentIndex: Int,
    totalCount: Int,
    photoName: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color.Black.copy(alpha = 0.7f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onClose,
                colors = IconButtonDefaults.iconButtonColors(
                    contentColor = Color.White
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "关闭",
                    modifier = Modifier.size(28.dp)
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = photoName,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$currentIndex / $totalCount",
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 14.sp
                )
            }

            // 占位保持居中
            Spacer(modifier = Modifier.size(48.dp))
        }
    }
}

/**
 * 底部栏
 */
@Composable
private fun ViewerBottomBar(
    photo: UnifiedPhotoItem?,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = Color.Black.copy(alpha = 0.7f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // 照片信息
            photo?.let {
                Text(
                    text = formatPhotoInfo(it),
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                SyncStatusIcon(status = it.syncStatus)
            }
        }
    }
}

/**
 * 格式化照片信息
 */
private fun formatPhotoInfo(photo: UnifiedPhotoItem): String {
    val date = Instant.ofEpochSecond(photo.modifiedTs)
        .atZone(ZoneId.systemDefault())
        .toLocalDateTime()
        .format(DateTimeFormatter.ofPattern("yyyy年MM月dd日 HH:mm"))
    val size = formatFileSize(photo.fileSize)
    return "$date · $size"
}

@Composable
private fun SyncStatusIcon(status: SyncStatus) {
    val (icon, desc) = when (status) {
        SyncStatus.LOCAL_ONLY -> return // 仅手机端不显示图标
        SyncStatus.CLOUD_ONLY -> Icons.Default.Cloud to "仅云端"
        SyncStatus.BOTH -> Icons.Default.Check to "双端"
    }
    Icon(
        imageVector = icon,
        contentDescription = desc,
        tint = Color.White.copy(alpha = 0.78f),
        modifier = Modifier.size(14.dp)
    )
}

/**
 * 格式化文件大小
 */
private fun formatFileSize(bytes: Long): String {
    return when {
        bytes >= 1_073_741_824 -> String.format("%.2f GB", bytes / 1_073_741_824.0)
        bytes >= 1_048_576 -> String.format("%.2f MB", bytes / 1_048_576.0)
        bytes >= 1_024 -> String.format("%.2f KB", bytes / 1_024.0)
        else -> "$bytes B"
    }
}

/**
 * 浮点插值，供双击缩放动画使用。
 */
private fun lerpFloat(start: Float, end: Float, fraction: Float): Float {
    return start + (end - start) * fraction
}
