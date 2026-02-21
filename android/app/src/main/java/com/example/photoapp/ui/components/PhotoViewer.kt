package com.example.photoapp.ui.components

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.photoapp.data.api.ApiConfig
import com.example.photoapp.data.model.PhotoMetaResponse
import com.example.photoapp.data.model.UnifiedPhotoItem
import com.example.photoapp.data.repository.PhotoRepository
import com.example.photoapp.data.repository.Result
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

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
    launchBoundsInWindow: Rect? = null,
    adminToken: String? = null
) {
    val context = LocalContext.current
    val view = LocalView.current
    val viewerBackgroundColor = MaterialTheme.colorScheme.background
    // 详情页顶部/底部导航与系统栏统一使用同一主色。
    val chromeBarColor = MaterialTheme.colorScheme.surface
    val chromeContentColor = MaterialTheme.colorScheme.onSurface
    val pagerState = rememberPagerState(
        initialPage = startIndex,
        pageCount = { photos.size }
    )
    val scope = rememberCoroutineScope()
    // 详情页默认隐藏上下工具栏，点击屏幕再显示。
    var controlsVisible by remember { mutableStateOf(false) }
    var pagerScrollEnabled by remember { mutableStateOf(true) }
    // 上滑后显示元信息面板。
    var detailVisible by remember { mutableStateOf(false) }
    // 元信息缓存：按云端 path 复用，减少重复请求。
    val metaCache = remember { mutableStateMapOf<String, PhotoMetaResponse>() }
    var metaLoading by remember { mutableStateOf(false) }
    var metaError by remember { mutableStateOf<String?>(null) }
    val repository = remember { PhotoRepository() }

    // 背景透明度 (下滑关闭时渐变)
    var backgroundAlpha by remember { mutableFloatStateOf(1f) }
    // 详情容器尺寸：用于把缩略图窗口坐标映射到全屏过渡矩阵。
    var viewerSize by remember { mutableStateOf(IntSize.Zero) }

    // 进入/退出过渡动画
    val enterAlpha = remember { Animatable(0f) }
    // 入场时缩略图放大过渡进度：0 -> 1
    val thumbRevealProgress = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        launch { enterAlpha.animateTo(1f, tween(280, easing = FastOutSlowInEasing)) }
        launch { thumbRevealProgress.animateTo(1f, tween(280, easing = FastOutSlowInEasing)) }
    }

    // 带退出动画的 dismiss
    val animatedDismiss: () -> Unit = remember(onDismiss) {
        {
            scope.launch {
                launch { enterAlpha.animateTo(0f, tween(220, easing = FastOutSlowInEasing)) }
            }.invokeOnCompletion { onDismiss() }
        }
    }

    // 监听页面变化重置控制栏显示
    LaunchedEffect(pagerState.currentPage) {
        pagerScrollEnabled = true
        metaError = null
    }

    LaunchedEffect(detailVisible, pagerState.currentPage, adminToken) {
        if (!detailVisible) return@LaunchedEffect
        val photo = photos.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        val cloudPath = photo.cloudPath
        if (cloudPath.isNullOrBlank()) {
            metaLoading = false
            metaError = "本地照片暂无云端 EXIF 数据"
            return@LaunchedEffect
        }
        val token = adminToken
        if (token.isNullOrBlank()) {
            metaLoading = false
            metaError = "未登录，无法读取照片元信息"
            return@LaunchedEffect
        }
        if (metaCache.containsKey(cloudPath)) {
            metaLoading = false
            metaError = null
            return@LaunchedEffect
        }
        metaLoading = true
        metaError = null
        when (val result = repository.adminPhotoMeta(token, cloudPath)) {
            is Result.Success -> {
                metaCache[cloudPath] = result.data
                metaLoading = false
            }
            is Result.Error -> {
                metaLoading = false
                metaError = result.exception.message
            }
        }
    }

    // 详情页显示时，同步系统栏颜色，避免与详情背景割裂。
    if (!view.isInEditMode) {
        // 点击后显示系统栏；默认沉浸隐藏。
        val showSystemBars = controlsVisible || detailVisible
        DisposableEffect(view, viewerBackgroundColor, chromeBarColor, showSystemBars) {
            val window = (view.context as Activity).window
            val controller = WindowCompat.getInsetsController(window, view)
            val oldStatusBarColor = window.statusBarColor
            val oldNavigationBarColor = window.navigationBarColor
            val oldLightStatus = controller.isAppearanceLightStatusBars
            val oldLightNav = controller.isAppearanceLightNavigationBars
            val oldBehavior = controller.systemBarsBehavior
            val barsType = WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars()

            // 隐藏状态下保持可手势临时呼出，显示状态下保持常规行为。
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (showSystemBars) {
                val targetColor = chromeBarColor.toArgb()
                val useDarkIcons = chromeBarColor.luminance() > 0.5f
                window.statusBarColor = targetColor
                window.navigationBarColor = targetColor
                controller.isAppearanceLightStatusBars = useDarkIcons
                controller.isAppearanceLightNavigationBars = useDarkIcons
                controller.show(barsType)
            } else {
                val targetColor = viewerBackgroundColor.toArgb()
                val useDarkIcons = viewerBackgroundColor.luminance() > 0.5f
                window.statusBarColor = targetColor
                window.navigationBarColor = targetColor
                controller.isAppearanceLightStatusBars = useDarkIcons
                controller.isAppearanceLightNavigationBars = useDarkIcons
                controller.hide(barsType)
            }

            onDispose {
                window.statusBarColor = oldStatusBarColor
                window.navigationBarColor = oldNavigationBarColor
                controller.isAppearanceLightStatusBars = oldLightStatus
                controller.isAppearanceLightNavigationBars = oldLightNav
                controller.systemBarsBehavior = oldBehavior
                controller.show(barsType)
            }
        }
    }

    BackHandler(onBack = animatedDismiss)
    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewerSize = it }
            .background(viewerBackgroundColor.copy(alpha = backgroundAlpha))
            .graphicsLayer {
                alpha = enterAlpha.value
            }
    ) {
            val launchOverlayVisible = thumbRevealProgress.value < 0.999f
            // 图片分页器
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // 共享元素阶段只显示缩略图放大，完成后再切到详情内容。
                        alpha = if (launchOverlayVisible) 0f else 1f
                    },
                userScrollEnabled = pagerScrollEnabled,
                key = { photos.getOrNull(it)?.uid ?: it }
            ) { page ->
                val photo = photos[page]
                ZoomableImageUnified(
                    photo = photo,
                    onTap = {
                        if (detailVisible) {
                            detailVisible = false
                        } else {
                            controlsVisible = !controlsVisible
                        }
                    },
                    onSwipeUp = {
                        detailVisible = true
                        controlsVisible = false
                    },
                    onZoomStateChanged = { zoomed ->
                        pagerScrollEnabled = !zoomed
                    },
                    onDismiss = animatedDismiss,
                    onDismissDrag = { progress ->
                        backgroundAlpha = 1f - progress
                    },
                    onDismissDragEnd = {
                        backgroundAlpha = 1f
                    },
                    adminToken = adminToken
                )
            }

            val launchPhoto = photos.getOrNull(startIndex)
            if (launchPhoto != null && launchOverlayVisible) {
                val launchModel = buildViewerThumbModel(launchPhoto, adminToken)
                    ?: buildViewerImageModel(launchPhoto, adminToken)
                val containerW = viewerSize.width.toFloat().coerceAtLeast(1f)
                val containerH = viewerSize.height.toFloat().coerceAtLeast(1f)
                val hasLaunchBounds = launchBoundsInWindow != null &&
                    launchBoundsInWindow.width > 1f &&
                    launchBoundsInWindow.height > 1f &&
                    viewerSize.width > 0 &&
                    viewerSize.height > 0
                val startScaleX = if (hasLaunchBounds) {
                    (launchBoundsInWindow!!.width / containerW).coerceIn(0.01f, 1f)
                } else {
                    1f
                }
                val startScaleY = if (hasLaunchBounds) {
                    (launchBoundsInWindow!!.height / containerH).coerceIn(0.01f, 1f)
                } else {
                    1f
                }
                val startTranslateX = if (hasLaunchBounds) {
                    launchBoundsInWindow!!.left + launchBoundsInWindow.width / 2f - containerW / 2f
                } else {
                    0f
                }
                val startTranslateY = if (hasLaunchBounds) {
                    launchBoundsInWindow!!.top + launchBoundsInWindow.height / 2f - containerH / 2f
                } else {
                    0f
                }
                val transitionProgress = thumbRevealProgress.value.coerceIn(0f, 1f)
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(launchModel)
                        .allowHardware(false)
                        .crossfade(false)
                        .build(),
                    contentDescription = launchPhoto.fileName,
                    // 与详情主图保持同样的 Fit 策略，过渡更自然。
                    contentScale = if (hasLaunchBounds) ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            // 共享元素：从被点击缩略图位置放大到全屏。
                            scaleX = lerpFloat(startScaleX, 1f, transitionProgress)
                            scaleY = lerpFloat(startScaleY, 1f, transitionProgress)
                            translationX = lerpFloat(startTranslateX, 0f, transitionProgress)
                            translationY = lerpFloat(startTranslateY, 0f, transitionProgress)
                            alpha = 1f
                        }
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
                    onClose = animatedDismiss,
                    containerColor = chromeBarColor,
                    contentColor = chromeContentColor,
                    modifier = Modifier.statusBarsPadding()
                )
            }

            // 底部控制栏
            AnimatedVisibility(
                visible = controlsVisible && !detailVisible,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                ViewerBottomBar(
                    photo = photos.getOrNull(pagerState.currentPage),
                    containerColor = chromeBarColor,
                    contentColor = chromeContentColor,
                    modifier = Modifier.navigationBarsPadding()
                )
            }

            val currentPhoto = photos.getOrNull(pagerState.currentPage)
            val currentMeta = currentPhoto?.cloudPath?.let { path -> metaCache[path] }
            AnimatedVisibility(
                visible = detailVisible,
                enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                PhotoMetaPanel(
                    photo = currentPhoto,
                    meta = currentMeta,
                    loading = metaLoading,
                    error = metaError,
                    onClose = { detailVisible = false },
                    containerColor = chromeBarColor,
                    contentColor = chromeContentColor,
                    modifier = Modifier.navigationBarsPadding()
                )
            }
    }
}

/**
 * 可缩放图片组件 - 现代化手势交互
 *
 * 特性：
 * 1. 双指缩放：基于 TransformableState，支持阻尼效果
 * 2. 双击缩放：智能中心点缩放，弹簧动画
 * 3. 拖拽平移：边界限制，弹簧回弹
 * 4. 惯性滑动：物理减速效果
 * 5. 下滑关闭：未缩放时垂直拖拽，背景渐变透明
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ZoomableImageUnified(
    photo: UnifiedPhotoItem,
    onTap: () -> Unit,
    onSwipeUp: () -> Unit,
    onZoomStateChanged: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onDismissDrag: (progress: Float) -> Unit,
    onDismissDragEnd: () -> Unit,
    adminToken: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    // ===== 状态定义 =====
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    // 原始图片尺寸（用于精准计算 Fit 后可拖拽边界）
    var sourceImageSize by remember { mutableStateOf(IntSize.Zero) }

    // 使用 Animatable 实现流畅动画
    val scaleAnim = remember { Animatable(1f) }
    val offsetXAnim = remember { Animatable(0f) }
    val offsetYAnim = remember { Animatable(0f) }

    // 下滑关闭：垂直偏移
    val dismissOffsetY = remember { Animatable(0f) }

    // 瞬时值用于手势跟踪
    var gestureScale by remember { mutableFloatStateOf(1f) }
    var gestureOffsetX by remember { mutableFloatStateOf(0f) }
    var gestureOffsetY by remember { mutableFloatStateOf(0f) }

    // 计算当前值
    val scale = scaleAnim.value
    val offsetX = offsetXAnim.value
    val offsetY = offsetYAnim.value
    val isZoomed = scale > 1.02f
    // 缩放比例提示：缩放时短暂显示，然后自动隐藏。
    var showScaleIndicator by remember { mutableStateOf(false) }
    var hideScaleIndicatorJob by remember { mutableStateOf<Job?>(null) }

    // dismiss 阈值 (150dp)
    val dismissThresholdPx = with(density) { 150.dp.toPx() }
    // 上滑唤起元信息阈值。
    val detailRevealThresholdPx = with(density) { 72.dp.toPx() }

    // 通知父组件
    LaunchedEffect(isZoomed) {
        onZoomStateChanged(isZoomed)
    }

    // 仅在缩放倍率变化时短暂显示提示，避免常驻遮挡。
    LaunchedEffect(scale) {
        if (scale <= 1.02f) {
            hideScaleIndicatorJob?.cancel()
            showScaleIndicator = false
            return@LaunchedEffect
        }
        showScaleIndicator = true
        hideScaleIndicatorJob?.cancel()
        hideScaleIndicatorJob = scope.launch {
            delay(800)
            showScaleIndicator = false
        }
    }

    // ===== 工具函数 =====
    fun calculateBaseContentSize(): Pair<Float, Float> {
        val viewportW = viewportSize.width.toFloat()
        val viewportH = viewportSize.height.toFloat()
        if (viewportW <= 0f || viewportH <= 0f) return 0f to 0f

        val imageW = sourceImageSize.width.toFloat()
        val imageH = sourceImageSize.height.toFloat()
        if (imageW <= 0f || imageH <= 0f) {
            // 图片未加载到真实尺寸前，使用视口兜底避免边界抖动。
            return viewportW to viewportH
        }

        // ContentScale.Fit 的基础显示尺寸
        val fitScale = min(viewportW / imageW, viewportH / imageH)
        return imageW * fitScale to imageH * fitScale
    }

    fun calculateMaxOffset(currentScale: Float): Pair<Float, Float> {
        if (viewportSize.width <= 0 || viewportSize.height <= 0 || currentScale <= 1f) {
            return 0f to 0f
        }
        val viewportW = viewportSize.width.toFloat()
        val viewportH = viewportSize.height.toFloat()
        val (baseW, baseH) = calculateBaseContentSize()
        val scaledW = baseW * currentScale
        val scaledH = baseH * currentScale
        // 只有图片尺寸超过视口后，才允许该方向平移。
        val maxX = max(0f, (scaledW - viewportW) / 2f)
        val maxY = max(0f, (scaledH - viewportH) / 2f)
        return maxX to maxY
    }

    fun damp(t: Float): Float = 1f - 1f / (1f + t)

    fun applyScaleDamping(rawScale: Float): Float {
        return when {
            rawScale < MIN_SCALE -> MIN_SCALE - (MIN_SCALE - rawScale) * 0.3f
            rawScale > MAX_SCALE -> MAX_SCALE + (rawScale - MAX_SCALE) * 0.2f
            else -> rawScale
        }
    }

    fun applyOffsetDamping(rawX: Float, rawY: Float, currentScale: Float): Pair<Float, Float> {
        if (currentScale <= 1.02f) return 0f to 0f
        val (maxX, maxY) = calculateMaxOffset(currentScale)

        val dampedX = when {
            rawX < -maxX -> -maxX - damp((-rawX - maxX) / max(maxX, 1f)) * maxX * 0.3f
            rawX > maxX -> maxX + damp((rawX - maxX) / max(maxX, 1f)) * maxX * 0.3f
            else -> rawX
        }

        val dampedY = when {
            rawY < -maxY -> -maxY - damp((-rawY - maxY) / max(maxY, 1f)) * maxY * 0.3f
            rawY > maxY -> maxY + damp((rawY - maxY) / max(maxY, 1f)) * maxY * 0.3f
            else -> rawY
        }

        return dampedX to dampedY
    }

    // ===== TransformableState 用于双指缩放 =====
    val transformableState = rememberTransformableState { zoomChange, panChange, _ ->
        val rawNewScale = gestureScale * zoomChange
        val newScale = applyScaleDamping(rawNewScale)

        val rawNewX = gestureOffsetX + panChange.x
        val rawNewY = gestureOffsetY + panChange.y
        val (dampedX, dampedY) = applyOffsetDamping(rawNewX, rawNewY, newScale)

        gestureScale = newScale
        gestureOffsetX = dampedX
        gestureOffsetY = dampedY

        scope.launch {
            scaleAnim.snapTo(newScale)
            offsetXAnim.snapTo(dampedX)
            offsetYAnim.snapTo(dampedY)
        }
    }

    // 手势结束后回弹
    LaunchedEffect(transformableState.isTransformInProgress) {
        if (!transformableState.isTransformInProgress) {
            when {
                scale < MIN_SCALE -> {
                    scaleAnim.animateTo(MIN_SCALE, springSpec)
                    gestureScale = MIN_SCALE
                }
                scale > MAX_SCALE -> {
                    scaleAnim.animateTo(MAX_SCALE, springSpec)
                    gestureScale = MAX_SCALE
                }
            }

            val (maxX, maxY) = calculateMaxOffset(scale)
            val targetX = offsetX.coerceIn(-maxX, maxX)
            val targetY = offsetY.coerceIn(-maxY, maxY)

            if (scale <= 1.02f) {
                launch { offsetXAnim.animateTo(0f, springSpec) }
                launch { offsetYAnim.animateTo(0f, springSpec) }
                gestureOffsetX = 0f
                gestureOffsetY = 0f
            } else {
                launch { offsetXAnim.animateTo(targetX, springSpec) }
                launch { offsetYAnim.animateTo(targetY, springSpec) }
                gestureOffsetX = targetX
                gestureOffsetY = targetY
            }
        }
    }

    // 当图片真实尺寸就绪后，重新收敛偏移，避免边界突变造成可拖拽范围异常。
    LaunchedEffect(sourceImageSize, viewportSize) {
        val (maxX, maxY) = calculateMaxOffset(scaleAnim.value)
        val targetX = offsetXAnim.value.coerceIn(-maxX, maxX)
        val targetY = offsetYAnim.value.coerceIn(-maxY, maxY)
        if (abs(targetX - offsetXAnim.value) > 0.5f || abs(targetY - offsetYAnim.value) > 0.5f) {
            launch { offsetXAnim.snapTo(targetX) }
            launch { offsetYAnim.snapTo(targetY) }
            gestureOffsetX = targetX
            gestureOffsetY = targetY
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it }
            // 统一手势处理：单击、双击、下滑关闭/拖拽平移
            .pointerInput(photo.uid) {
                val velocityTracker = VelocityTracker()
                var flingJob: kotlinx.coroutines.Job? = null

                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    velocityTracker.resetTracking()
                    flingJob?.cancel()

                    var drag = Offset.Zero
                    var wasTap = true
                    var isDismissing = false
                    var isSwipeUpDragging = false
                    var isZoomedDragging = false
                    val tapSlop = viewConfiguration.touchSlop
                    val downTime = firstDown.uptimeMillis

                    // 追踪拖拽
                    while (true) {
                        val event = awaitPointerEvent()
                        val changes = event.changes

                        // 多指 → 让 transformable 处理
                        if (changes.size > 1) {
                            break
                        }

                        val change = changes.first()

                        if (!change.pressed) {
                            // 手指抬起
                            val elapsed = change.uptimeMillis - downTime
                            val totalDrag = hypot(drag.x, drag.y)

                            if (wasTap && totalDrag < tapSlop && elapsed < 300L) {
                                // 可能是 tap 或 double-tap
                                // 等待第二次 tap
                                var secondTap = false
                                try {
                                    withTimeout(300L) {
                                        awaitFirstDown(requireUnconsumed = false)
                                        // 等第二次抬起
                                        var secondDrag = Offset.Zero
                                        while (true) {
                                            val ev2 = awaitPointerEvent()
                                            val ch2 = ev2.changes.first()
                                            if (ch2.positionChanged()) {
                                                secondDrag += ch2.positionChange()
                                            }
                                            if (!ch2.pressed) {
                                                val secondTotal = hypot(secondDrag.x, secondDrag.y)
                                                if (secondTotal < tapSlop) {
                                                    secondTap = true
                                                }
                                                break
                                            }
                                        }
                                    }
                                } catch (_: androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException) {
                                    // 超时 = 单击
                                }

                                if (secondTap) {
                                    // 双击缩放
                                    val tapCenter = firstDown.position
                                    val currentScale = scaleAnim.value
                                    // 智能双击缩放：以宽度填满为目标，capped 2x~3x
                                    val targetScale = if (currentScale > 1.05f) {
                                        1f
                                    } else {
                                        DOUBLE_TAP_SCALE
                                    }
                                    val viewCenter = Offset(
                                        viewportSize.width / 2f,
                                        viewportSize.height / 2f
                                    )

                                    scope.launch {
                                        if (targetScale <= 1f) {
                                            launch { scaleAnim.animateTo(1f, doubleTapSpec) }
                                            launch { offsetXAnim.animateTo(0f, doubleTapSpec) }
                                            launch { offsetYAnim.animateTo(0f, doubleTapSpec) }
                                            gestureScale = 1f
                                            gestureOffsetX = 0f
                                            gestureOffsetY = 0f
                                        } else {
                                            val delta = viewCenter - tapCenter
                                            val (maxX, maxY) = calculateMaxOffset(targetScale)
                                            val targetX = (delta.x * 0.5f).coerceIn(-maxX, maxX)
                                            val targetY = (delta.y * 0.5f).coerceIn(-maxY, maxY)

                                            launch { scaleAnim.animateTo(targetScale, doubleTapSpec) }
                                            launch { offsetXAnim.animateTo(targetX, doubleTapSpec) }
                                            launch { offsetYAnim.animateTo(targetY, doubleTapSpec) }
                                            gestureScale = targetScale
                                            gestureOffsetX = targetX
                                            gestureOffsetY = targetY
                                        }
                                    }
                                } else {
                                    // 单击
                                    onTap()
                                }
                            } else if (isSwipeUpDragging) {
                                if (-drag.y > detailRevealThresholdPx) {
                                    onSwipeUp()
                                }
                                onDismissDragEnd()
                            } else if (isDismissing) {
                                // 下滑关闭结束
                                val currentDismissY = dismissOffsetY.value
                                val velocity = try {
                                    velocityTracker.calculateVelocity()
                                } catch (_: Exception) { null }
                                val vy = velocity?.y ?: 0f

                                if (abs(currentDismissY) > dismissThresholdPx || abs(vy) > 1500f) {
                                    // 超过阈值 → 关闭
                                    scope.launch {
                                        val targetY = if (currentDismissY > 0) viewportSize.height.toFloat() else -viewportSize.height.toFloat()
                                        dismissOffsetY.animateTo(targetY, tween(200, easing = FastOutSlowInEasing))
                                        onDismiss()
                                    }
                                } else {
                                    // 回弹
                                    scope.launch {
                                        dismissOffsetY.animateTo(0f, springSpec)
                                        onDismissDragEnd()
                                    }
                                }
                            } else if (isZoomedDragging) {
                                // 缩放状态下拖拽结束 → 惯性
                                val velocity = try {
                                    velocityTracker.calculateVelocity()
                                } catch (_: Exception) { null }
                                val vx = (velocity?.x ?: 0f).coerceIn(-8000f, 8000f)
                                val vy = (velocity?.y ?: 0f).coerceIn(-8000f, 8000f)
                                val speed = hypot(vx, vy)

                                flingJob = scope.launch {
                                    if (speed < 500f) {
                                        val (maxX, maxY) = calculateMaxOffset(scaleAnim.value)
                                        val targetX = offsetXAnim.value.coerceIn(-maxX, maxX)
                                        val targetY = offsetYAnim.value.coerceIn(-maxY, maxY)
                                        launch { offsetXAnim.animateTo(targetX, springSpec) }
                                        launch { offsetYAnim.animateTo(targetY, springSpec) }
                                        gestureOffsetX = targetX
                                        gestureOffsetY = targetY
                                    } else {
                                        val decel = 1200f
                                        val duration = (speed / decel).coerceIn(0.1f, 0.5f)
                                        val travelX = vx * duration / 2f * 0.6f
                                        val travelY = vy * duration / 2f * 0.6f

                                        val (maxX, maxY) = calculateMaxOffset(scaleAnim.value)
                                        val targetX = (offsetXAnim.value + travelX).coerceIn(-maxX, maxX)
                                        val targetY = (offsetYAnim.value + travelY).coerceIn(-maxY, maxY)

                                        launch {
                                            offsetXAnim.animateTo(
                                                targetX,
                                                tween((duration * 800).toInt(), easing = tweenEasing)
                                            )
                                        }
                                        launch {
                                            offsetYAnim.animateTo(
                                                targetY,
                                                tween((duration * 800).toInt(), easing = tweenEasing)
                                            )
                                        }
                                        gestureOffsetX = targetX
                                        gestureOffsetY = targetY
                                    }
                                }
                            }
                            break
                        }

                        // 手指移动中
                        if (change.positionChanged()) {
                            val dragDelta = change.positionChange()
                            drag += dragDelta
                            val totalDrag = hypot(drag.x, drag.y)

                            if (totalDrag > tapSlop) {
                                wasTap = false

                                val currentScale = scaleAnim.value
                                val zoomed = currentScale > 1.02f

                                if (!zoomed && !isZoomedDragging) {
                                    // 未缩放 → 判断方向
                                    if (!isDismissing && !isSwipeUpDragging && abs(drag.y) > abs(drag.x) * 1.2f) {
                                        if (drag.y > 0f) {
                                            // 向下拖拽：关闭手势。
                                            isDismissing = true
                                        } else {
                                            // 向上拖拽：显示元信息面板。
                                            isSwipeUpDragging = true
                                        }
                                    } else if (!isDismissing && !isSwipeUpDragging) {
                                        // 水平拖拽 → 不消费，交给 pager
                                        break
                                    }

                                    if (isDismissing) {
                                        change.consume()
                                        val newDismissY = dismissOffsetY.value + dragDelta.y * 0.9f
                                        scope.launch { dismissOffsetY.snapTo(newDismissY) }
                                        val progress = (abs(newDismissY) / dismissThresholdPx).coerceIn(0f, 1f) * 0.6f
                                        onDismissDrag(progress)
                                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    } else if (isSwipeUpDragging) {
                                        change.consume()
                                    }
                                } else {
                                    // 已缩放 → 拖拽平移
                                    isZoomedDragging = true
                                    change.consume()

                                    val dragMultiplier = 0.95f
                                    val rawNewX = offsetXAnim.value + dragDelta.x * dragMultiplier
                                    val rawNewY = offsetYAnim.value + dragDelta.y * dragMultiplier
                                    val (dampedX, dampedY) = applyOffsetDamping(rawNewX, rawNewY, currentScale)

                                    gestureOffsetX = dampedX
                                    gestureOffsetY = dampedY
                                    scope.launch {
                                        offsetXAnim.snapTo(dampedX)
                                        offsetYAnim.snapTo(dampedY)
                                    }
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                }
                            }
                        }
                    }
                }
            }
            // 双指缩放
            .transformable(
                state = transformableState,
                canPan = { false }
            ),
        contentAlignment = Alignment.Center
    ) {
        // 详情页内：先显示 thumb，viewer 就绪后直接切换到大图。
        val thumbModelData = buildViewerThumbModel(photo, adminToken)
        val modelData = buildViewerImageModel(photo, adminToken)
        var detailReady by remember(photo.uid) { mutableStateOf(false) }

        if (thumbModelData != null && !detailReady) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(thumbModelData)
                    .allowHardware(true)
                    .crossfade(false)
                    .build(),
                contentDescription = photo.fileName,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY + dismissOffsetY.value
                    }
            )
        }

        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(modelData)
                .allowHardware(false)
                .crossfade(false)
                .build(),
            onLoading = {
                detailReady = false
            },
            onSuccess = { state ->
                detailReady = true
                val drawable = state.result.drawable
                sourceImageSize = IntSize(
                    width = drawable.intrinsicWidth.coerceAtLeast(0),
                    height = drawable.intrinsicHeight.coerceAtLeast(0)
                )
            },
            onError = {
                // 高清失败时保留缩略层，不让画面闪黑。
                if (thumbModelData == null) {
                    detailReady = true
                }
            },
            contentDescription = photo.fileName,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                    translationY = offsetY + dismissOffsetY.value
                    // 有缩略图时等待 viewer 解码完成后再显示，避免半加载闪烁。
                    alpha = if (detailReady || thumbModelData == null) 1f else 0f
                }
        )

        // 缩放比例指示器
        AnimatedVisibility(
            visible = showScaleIndicator && scale > 1.02f,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.6f)
            ) {
                Text(
                    text = "${(scale * 100).toInt()}%",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

private fun buildViewerImageModel(photo: UnifiedPhotoItem, adminToken: String?): String? {
    if (!photo.localUri.isNullOrBlank()) {
        return photo.localUri
    }
    if (photo.cloudPath.isNullOrBlank()) {
        return null
    }
    return if (adminToken.isNullOrBlank()) {
        ApiConfig.buildRawPhotoUrl(photo.cloudPath)
    } else {
        ApiConfig.buildPreviewUrl(
            path = photo.cloudPath,
            size = "viewer",
            token = adminToken
        )
    }
}

private fun lerpFloat(start: Float, end: Float, fraction: Float): Float {
    return start + (end - start) * fraction
}

private fun buildViewerThumbModel(photo: UnifiedPhotoItem, adminToken: String?): String? {
    if (!photo.localUri.isNullOrBlank()) {
        return photo.localUri
    }
    if (photo.cloudPath.isNullOrBlank()) {
        return null
    }
    return ApiConfig.buildPreviewUrl(
        path = photo.cloudPath,
        size = "thumb",
        token = adminToken
    )
}

// ===== 动画配置 =====

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 5f
private const val DOUBLE_TAP_SCALE = 2.5f

// 双击缩放动画 - 快速流畅
private val doubleTapSpec = tween<Float>(
    durationMillis = 250,
    easing = FastOutSlowInEasing
)

// 弹簧回弹动画 - 临界阻尼，接近 Google Photos 的"粘稠"手感
private val springSpec = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow
)

// 惯性滑动缓动
private val tweenEasing = androidx.compose.animation.core.LinearOutSlowInEasing

// ===== 底部组件 =====

/**
 * 顶部栏
 */
@Composable
private fun ViewerTopBar(
    currentIndex: Int,
    totalCount: Int,
    photoName: String,
    onClose: () -> Unit,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = containerColor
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
                    contentColor = contentColor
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
                    color = contentColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$currentIndex / $totalCount",
                    color = contentColor.copy(alpha = 0.7f),
                    fontSize = 14.sp
                )
            }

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
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = containerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            photo?.let {
                Text(
                    text = formatPhotoInfo(it),
                    color = contentColor.copy(alpha = 0.8f),
                    fontSize = 14.sp
                )
            }
        }
    }
}

@Composable
private fun PhotoMetaPanel(
    photo: UnifiedPhotoItem?,
    meta: PhotoMetaResponse?,
    loading: Boolean,
    error: String?,
    onClose: () -> Unit,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = containerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "照片详细信息",
                    color = contentColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                IconButton(
                    onClick = onClose,
                    colors = IconButtonDefaults.iconButtonColors(contentColor = contentColor)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "关闭详情"
                    )
                }
            }

            if (loading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = contentColor
                    )
                }
            } else {
                if (!error.isNullOrBlank()) {
                    Text(
                        text = "读取元信息失败：$error",
                        color = Color(0xFFFFB4B4),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                val resolution = if (meta?.width != null && meta.height != null) {
                    "${meta.width} x ${meta.height}"
                } else {
                    null
                }
                val camera = listOfNotNull(meta?.make, meta?.model)
                    .joinToString(" ")
                    .ifBlank { null }
                val location = if (meta?.latitude != null && meta.longitude != null) {
                    "${String.format("%.6f", meta.latitude)}, ${String.format("%.6f", meta.longitude)}"
                } else {
                    null
                }

                MetaRow("文件名", meta?.fileName ?: photo?.fileName, contentColor)
                MetaRow("拍摄时间", meta?.dateTimeOriginal ?: photo?.let { formatPhotoDate(it.modifiedTs) }, contentColor)
                MetaRow("文件大小", meta?.fileSize?.let { formatFileSize(it) } ?: photo?.let { formatFileSize(it.fileSize) }, contentColor)
                MetaRow("分辨率", resolution, contentColor)
                MetaRow("相机", camera, contentColor)
                MetaRow("镜头", meta?.lensModel, contentColor)
                MetaRow("光圈", meta?.fNumber, contentColor)
                MetaRow("快门", meta?.exposureTime, contentColor)
                MetaRow("ISO", meta?.iso?.toString(), contentColor)
                MetaRow("焦距", meta?.focalLength, contentColor)
                MetaRow("方向", meta?.orientation, contentColor)
                MetaRow("软件", meta?.software, contentColor)
                MetaRow("坐标", location, contentColor)
                MetaRow("文件路径", meta?.path ?: photo?.cloudPath, contentColor)
            }
        }
    }
}

@Composable
private fun MetaRow(label: String, value: String?, contentColor: Color) {
    if (value.isNullOrBlank()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            color = contentColor.copy(alpha = 0.72f),
            fontSize = 13.sp,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            color = contentColor,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * 格式化照片信息
 */
private fun formatPhotoInfo(photo: UnifiedPhotoItem): String {
    val date = formatPhotoDate(photo.modifiedTs)
    val size = formatFileSize(photo.fileSize)
    return "$date · $size"
}

private fun formatPhotoDate(timestampSec: Long): String {
    return Instant.ofEpochSecond(timestampSec)
        .atZone(ZoneId.systemDefault())
        .toLocalDateTime()
        .format(DateTimeFormatter.ofPattern("yyyy年MM月dd日 HH:mm"))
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
