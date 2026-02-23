package com.example.photoapp.ui.components

import android.app.Activity
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Size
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
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.photoapp.data.api.ApiConfig
import com.example.photoapp.data.model.PhotoMetaResponse
import com.example.photoapp.data.model.UnifiedPhotoItem
import com.example.photoapp.data.repository.PhotoRepository
import com.example.photoapp.data.repository.Result
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 沉浸式照片查看器 - 全屏体验
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImmersivePhotoViewer(
    photos: List<UnifiedPhotoItem>,
    startIndex: Int,
    // 顶部“xx/xxx”中的当前序号映射（uid -> 全局序号，1-based）。
    displayIndexByUid: Map<String, Int> = emptyMap(),
    // 顶部“xx/xxx”中的总数；未传时回退为当前浏览列表总数。
    displayTotalCount: Int? = null,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    launchBoundsInWindow: Rect? = null,
    // 打开详情的会话标识：用于冻结共享元素起点，避免后续 recomposition 改写起点造成闪动。
    openSessionToken: Int = 0,
    adminToken: String? = null
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    // 详情头部显示的总数：优先使用外部传入的照片墙总数。
    val shownTotalCount = (displayTotalCount ?: photos.size).let { total ->
        if (total > 0) total else photos.size
    }
    val viewerBackgroundColor = MaterialTheme.colorScheme.background
    // 详情页顶部/底部导航与系统栏统一使用同一主色。
    val chromeBarColor = MaterialTheme.colorScheme.surface
    val chromeContentColor = MaterialTheme.colorScheme.onSurface
    // 与网格缩略图保持同样请求尺寸，尽量命中内存缓存。
    val gridThumbSizePx = with(density) { 118.dp.roundToPx() }
    val pagerState = rememberPagerState(
        initialPage = startIndex,
        pageCount = { photos.size }
    )
    val scope = rememberCoroutineScope()
    // 详情页默认显示上下工具栏，点击屏幕切换。
    var controlsVisible by remember { mutableStateOf(true) }
    var pagerScrollEnabled by remember { mutableStateOf(true) }
    // 上滑后显示元信息面板。
    var detailVisible by remember { mutableStateOf(false) }
    // 元信息缓存：按云端 path 复用，减少重复请求。
    val metaCache = remember { mutableStateMapOf<String, PhotoMetaResponse>() }
    var metaLoading by remember { mutableStateOf(false) }
    var metaError by remember { mutableStateOf<String?>(null) }
    val repository = remember { PhotoRepository() }
    val launchPhoto = photos.getOrNull(startIndex)
    // 冻结共享元素起点：以打开时的 bounds 为准，避免后续状态变化导致“先显示全屏再回退动画”的闪动。
    val frozenLaunchBoundsInWindow = remember(openSessionToken) { launchBoundsInWindow }

    // 背景透明度 (下滑关闭时渐变)
    var backgroundAlpha by remember { mutableFloatStateOf(1f) }
    // 详情容器尺寸：用于把缩略图窗口坐标映射到全屏过渡矩阵。
    var viewerSize by remember { mutableStateOf(IntSize.Zero) }
    // 详情容器在窗口中的矩形：用于把 launchBounds(窗口坐标) 转成详情局部坐标。
    var viewerBoundsInWindow by remember { mutableStateOf<Rect?>(null) }
    // 共享元素缩略图是否已就绪（就绪后才播放放大动画，避免白屏）。
    var sharedThumbReady by remember(launchPhoto?.uid, launchBoundsInWindow) {
        mutableStateOf(false)
    }
    // 共享缩略图原始宽高比：用于从照片墙裁切窗口反推“裁切前内容矩形”。
    var sharedThumbAspect by remember(launchPhoto?.uid, launchBoundsInWindow) {
        mutableFloatStateOf(0f)
    }
    // 退出过渡动画（入场不淡入，直接可见）
    val enterAlpha = remember { Animatable(1f) }
    // 入场时缩略图放大过渡进度：0 -> 1
    val thumbRevealProgress = remember { Animatable(0f) }
    // 入场动画是否已正式开始：用于锁定首帧为缩略图原始裁剪大小。
    var enterAnimationStarted by remember { mutableStateOf(false) }
    // 退场时共享元素回收进度：0 -> 1（全屏 -> 缩略图位置）。
    val dismissProgress = remember { Animatable(0f) }
    // 退场动画状态：防止重复触发关闭。
    var dismissing by remember { mutableStateOf(false) }
    // 退场动画使用的媒体：优先当前页，保证视觉连续。
    var dismissOverlayPhoto by remember { mutableStateOf<UnifiedPhotoItem?>(null) }
    // 退场浮层宽高比缓存，避免跨页关闭时比例跳变。
    var dismissOverlayAspect by remember { mutableFloatStateOf(0f) }
    // 退场浮层是否已拿到首帧；未就绪前不隐藏 pager，避免开始闪动。
    var dismissOverlayReady by remember { mutableStateOf(false) }

    // 是否有共享元素起点（不依赖 viewerSize，用于入场动画策略判断）。
    val hasSharedElementOrigin = frozenLaunchBoundsInWindow != null &&
        frozenLaunchBoundsInWindow.width > 1f &&
        frozenLaunchBoundsInWindow.height > 1f
    // 详情容器在 window 坐标中的 bounds 是否已就绪。
    val viewerBoundsReady = viewerBoundsInWindow != null
    // 有起点但布局尺寸未就绪时，仍处于共享元素准备阶段。
    val waitingSharedLayout = hasSharedElementOrigin &&
        (viewerSize.width <= 0 || viewerSize.height <= 0 || !viewerBoundsReady)
    // 动画可执行条件：有有效起点 + 容器尺寸与容器 window-bounds 都已就绪。
    val hasLaunchBounds = launchPhoto != null &&
        hasSharedElementOrigin &&
        viewerBoundsReady &&
        viewerSize.width > 0 &&
        viewerSize.height > 0

    // 共享元素进行中（只在缩略图就绪后才真正进入动画阶段）。
    val sharedGrowActive = hasLaunchBounds &&
        sharedThumbReady &&
        thumbRevealProgress.value < 0.999f
    // 包含"缩略图等待加载 + 放大动画进行中"两个阶段；展开完成后立即切到 pager，不做交叉淡出。
    val sharedElementOverlayVisible = waitingSharedLayout || (
        hasLaunchBounds &&
            (sharedGrowActive || !sharedThumbReady)
        )
    // 共享元素反向回收进行中。
    val sharedDismissActive = dismissing &&
        hasLaunchBounds &&
        dismissOverlayPhoto != null
    // 入场/退场任一阶段都需要覆盖 pager。
    val sharedOverlayVisible = sharedElementOverlayVisible || sharedDismissActive
    // 两阶段入场门控：先完成照片共享动画，再显示上下控制栏。
    val chromeEnterReady = !sharedElementOverlayVisible
    val chromeControlsVisible = controlsVisible && chromeEnterReady

    // key(viewerSessionToken) 已保证每次打开是全新 composable，remember 初始值即正确状态。
    // 仅处理无共享元素起点的降级：直接跳过动画。
    LaunchedEffect(hasSharedElementOrigin) {
        if (!hasSharedElementOrigin) {
            thumbRevealProgress.snapTo(1f)
            sharedThumbReady = true
            enterAnimationStarted = true
        }
    }

    LaunchedEffect(sharedThumbReady, hasLaunchBounds) {
        if (hasLaunchBounds && sharedThumbReady && thumbRevealProgress.value < 0.999f) {
            // 先稳定一帧缩略图起点，再启动过渡，避免首帧尺寸突变。
            if (!enterAnimationStarted) {
                enterAnimationStarted = true
                delay(16)
            }
            thumbRevealProgress.animateTo(
                1f,
                tween(durationMillis = SharedElementGrowDurationMs, easing = FastOutSlowInEasing)
            )
            // 展开完成后 sharedElementOverlayVisible 自动变 false，pager 瞬切显示。
        }
    }

    // 共享缩略图在弱网/取消场景下可能长时间不回调，超时后直接退化到无共享动画，避免黑屏卡住。
    LaunchedEffect(launchPhoto?.uid, frozenLaunchBoundsInWindow, hasLaunchBounds, sharedThumbReady, openSessionToken) {
        if (!hasLaunchBounds || sharedThumbReady) return@LaunchedEffect
        delay(SharedThumbFallbackTimeoutMs.toLong())
        if (!sharedThumbReady) {
            thumbRevealProgress.snapTo(1f)
            sharedThumbReady = true
            enterAnimationStarted = true
        }
    }

    // 关闭详情：有共享起点时执行与入场相反的回收动画。
    val animatedDismiss: () -> Unit = dismiss@{
        if (dismissing) return@dismiss
        val currentPhoto = photos.getOrNull(pagerState.currentPage) ?: launchPhoto
        if (!hasLaunchBounds || currentPhoto == null) {
            backgroundAlpha = 1f
            sharedThumbReady = true
            scope.launch { thumbRevealProgress.snapTo(1f) }
            onDismiss()
            return@dismiss
        }
        dismissing = true
        dismissOverlayPhoto = currentPhoto
        // 退场优先复用入场阶段确定的宽高比，保证路径与入场反向对称。
        dismissOverlayAspect = sharedThumbAspect.takeIf { it > 0f } ?: 0f
        dismissOverlayReady = false
        controlsVisible = false
        detailVisible = false
        // 保证退场起点稳定：先回到完整详情态再执行回收。
        backgroundAlpha = 1f
        scope.launch {
            sharedThumbReady = true
            thumbRevealProgress.snapTo(1f)
            dismissProgress.snapTo(0f)
            dismissProgress.animateTo(
                1f,
                tween(durationMillis = SharedElementShrinkDurationMs, easing = FastOutSlowInEasing)
            )
            onDismiss()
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
        // 共享元素阶段保持原页面系统栏状态，避免入场瞬间闪动。
        // 退场共享动画期间强制维持系统栏可见，避免 onDispose 时主页面发生可见抖动。
        // 系统栏仍按用户控制态驱动，避免入场早期“先隐藏再显示”导致底层照片墙抖动感。
        val showSystemBars = controlsVisible ||
            detailVisible ||
            sharedDismissActive ||
            (sharedElementOverlayVisible && sharedThumbReady)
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
            .onGloballyPositioned { coordinates ->
                // 与照片墙起点使用同一来源：positionInWindow + size，避免坐标来源不一致。
                val position = coordinates.positionInWindow()
                viewerBoundsInWindow = Rect(
                    left = position.x,
                    top = position.y,
                    right = position.x + coordinates.size.width.toFloat(),
                    bottom = position.y + coordinates.size.height.toFloat()
                )
            }
            .background(
                viewerBackgroundColor.copy(
                    alpha = when {
                        // 共享缩略图未就绪时，不画全屏背景，避免“先白一下再动画”。
                        hasSharedElementOrigin && sharedElementOverlayVisible && !sharedThumbReady -> 0f
                        // 退场时背景跟随回收进度淡出。
                        sharedDismissActive -> (1f - dismissProgress.value).coerceIn(0f, 1f) * backgroundAlpha
                        // 共享缩略图就绪后，再跟随展开进度渐显背景。
                        sharedElementOverlayVisible && hasLaunchBounds && sharedThumbReady -> {
                            thumbRevealProgress.value * backgroundAlpha
                        }
                        else -> backgroundAlpha
                    }
                )
            )
            .graphicsLayer {
                alpha = enterAlpha.value
            }
    ) {
            // 图片分页器
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        // 入场共享层可直接覆盖；退场需等浮层首帧就绪后再隐藏 pager，避免首帧闪白。
                        val shouldHidePager = when {
                            !sharedOverlayVisible -> false
                            sharedDismissActive -> dismissOverlayReady
                            else -> true
                        }
                        alpha = if (shouldHidePager) 0f else 1f
                    },
                userScrollEnabled = pagerScrollEnabled,
                key = { photos.getOrNull(it)?.uid ?: it }
            ) { page ->
                val photo = photos[page]
                if (isVideoMedia(photo.mediaType)) {
                    VideoPlayerUnified(
                        photo = photo,
                        isActive = page == pagerState.currentPage,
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
                        adminToken = adminToken
                    )
                } else {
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
            }

            // 共享元素浮层：布局未就绪时也先画出“起点缩略图”，避免首帧闪出全屏详情图。
            val launchBounds = frozenLaunchBoundsInWindow
            val viewerBounds = viewerBoundsInWindow
            val launchBoundsLocal = if (launchBounds != null && viewerBounds != null) {
                Rect(
                    left = launchBounds.left - viewerBounds.left,
                    top = launchBounds.top - viewerBounds.top,
                    right = launchBounds.right - viewerBounds.left,
                    bottom = launchBounds.bottom - viewerBounds.top
                )
            } else {
                null
            }
            // boundsInWindow 坐标在同一坐标系下可直接使用，避免额外单位缩放造成起始尺寸误差。
            val launchBoundsLocalPx = launchBoundsLocal
            val overlayPhoto = if (sharedDismissActive) dismissOverlayPhoto else launchPhoto
            if (
                overlayPhoto != null &&
                launchBoundsLocalPx != null &&
                hasSharedElementOrigin &&
                sharedOverlayVisible
            ) {
                // 共享层优先使用 thumb URL，与照片墙缓存 key 一致，确保命中内存缓存实现秒开。
                val overlayModel = buildViewerThumbModel(overlayPhoto, adminToken)
                    ?: buildViewerImageModel(overlayPhoto, adminToken)
                val containerW = viewerSize.width.toFloat().coerceAtLeast(1f)
                val containerH = viewerSize.height.toFloat().coerceAtLeast(1f)
                val transitionProgress = if (sharedDismissActive) {
                    dismissProgress.value.coerceIn(0f, 1f)
                } else {
                    when {
                        // 布局未就绪：先停在起点，避免闪动。
                        !hasLaunchBounds -> 0f
                        // 缩略图未就绪前，固定停在起点，避免先用终态尺寸参与计算。
                        !sharedThumbReady -> 0f
                        // 缩略图刚就绪时先锁一帧起点，保证起始尺寸与裁剪后缩略图一致。
                        !enterAnimationStarted -> 0f
                        sharedGrowActive -> thumbRevealProgress.value.coerceIn(0f, 1f)
                        else -> 1f
                    }
                }
                // 优先使用媒体真实宽高比，避免动画过程中从“占位宽高比”跳到“真实宽高比”。
                val metaAspect = if ((overlayPhoto.width ?: 0) > 0 && (overlayPhoto.height ?: 0) > 0) {
                    overlayPhoto.width!!.toFloat() / overlayPhoto.height!!.toFloat()
                } else {
                    null
                }
                val fallbackAspect = (metaAspect ?: (launchBoundsLocalPx.width / launchBoundsLocalPx.height))
                    .takeIf { it.isFinite() && it > 0f } ?: 1f
                val imageAspect = when {
                    sharedDismissActive && dismissOverlayAspect > 0f -> dismissOverlayAspect
                    !sharedDismissActive && sharedThumbAspect > 0f -> sharedThumbAspect
                    else -> fallbackAspect
                }
                val viewerFitRect = computeFitRect(containerW, containerH, imageAspect)
                // 与照片墙缩略图圆角一致：入场 2dp->0dp；退场 0dp->2dp。
                val cornerRadius = if (sharedDismissActive) {
                    lerpFloat(0f, 2f, transitionProgress)
                } else {
                    lerpFloat(2f, 0f, transitionProgress)
                }

                val overlayRequest = remember(overlayModel, openSessionToken, sharedDismissActive) {
                    ImageRequest.Builder(context)
                        .data(overlayModel)
                        .allowHardware(true)
                        .precision(Precision.INEXACT)
                        .apply {
                            val keyModel = overlayModel
                            if (!keyModel.isNullOrBlank()) {
                                memoryCacheKey(buildThumbMemoryCacheKey(keyModel, gridThumbSizePx))
                            }
                        }
                        .scale(Scale.FILL)
                        .size(gridThumbSizePx, gridThumbSizePx)
                        .crossfade(false)
                        .build()
                }
                val localOverlayUri = overlayPhoto.localUri
                // 本地共享层缩略图尺寸按起点实际尺寸计算，不受固定值限制。
                val localOverlayThumbSizePx = remember(launchBoundsLocalPx) {
                    val launchEdge = max(launchBoundsLocalPx.width, launchBoundsLocalPx.height)
                        .coerceAtLeast(1f)
                    (launchEdge * LocalOverlayThumbOversampleFactor)
                        .roundToInt()
                        .coerceAtLeast(1)
                }
                val localOverlayAspectRatio = if ((overlayPhoto.width ?: 0) > 0 && (overlayPhoto.height ?: 0) > 0) {
                    overlayPhoto.width!!.toFloat() / overlayPhoto.height!!.toFloat()
                } else {
                    null
                }

                // 简化共享元素：图片直接 Crop 填满 viewportRect（与照片墙一致）。
                // viewport 从 cellRect 过渡到 viewerFitRect 的过程中，
                // 宽高比逐渐接近图片比例，Crop 自然从有裁切过渡到无裁切。
                val viewportRect = if (sharedDismissActive) {
                    lerpRect(
                        start = viewerFitRect,
                        end = launchBoundsLocalPx,
                        fraction = transitionProgress
                    )
                } else {
                    lerpRect(
                        start = launchBoundsLocalPx,
                        end = viewerFitRect,
                        fraction = transitionProgress
                    )
                }

                Box(
                    modifier = Modifier
                        .size(
                            width = with(density) { viewportRect.width.toDp() },
                            height = with(density) { viewportRect.height.toDp() }
                        )
                        .graphicsLayer {
                            // 使用浮点平移，避免 IntOffset 取整导致最后一帧抖动。
                            translationX = viewportRect.left
                            translationY = viewportRect.top
                            shape = RoundedCornerShape(cornerRadius.dp)
                            clip = true
                            alpha = 1f
                        }
                ) {
                    if (!localOverlayUri.isNullOrBlank()) {
                        SharedOverlayLocalThumbnail(
                            context = context,
                            localUri = localOverlayUri,
                            thumbSizePx = localOverlayThumbSizePx,
                            aspectRatio = localOverlayAspectRatio,
                            contentDescription = overlayPhoto.fileName,
                            onReady = { width, height ->
                                if (width > 0 && height > 0) {
                                    val aspect = width.toFloat() / height.toFloat()
                                    if (sharedDismissActive) {
                                        if (dismissOverlayAspect <= 0f) {
                                            dismissOverlayAspect = aspect
                                        }
                                    } else {
                                        if (sharedThumbAspect <= 0f) {
                                            sharedThumbAspect = aspect
                                        }
                                    }
                                }
                                if (sharedDismissActive) {
                                    dismissOverlayReady = true
                                } else {
                                    sharedThumbReady = true
                                }
                            },
                            onError = {
                                if (sharedDismissActive) {
                                    dismissOverlayReady = true
                                } else {
                                    sharedThumbReady = true
                                    scope.launch { thumbRevealProgress.snapTo(1f) }
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        AsyncImage(
                            model = overlayRequest,
                            onSuccess = { state ->
                                val drawable = state.result.drawable
                                val iw = drawable.intrinsicWidth
                                val ih = drawable.intrinsicHeight
                                if (iw > 0 && ih > 0) {
                                    val aspect = iw.toFloat() / ih.toFloat()
                                    if (sharedDismissActive) {
                                        if (dismissOverlayAspect <= 0f) {
                                            dismissOverlayAspect = aspect
                                        }
                                    } else {
                                        if (sharedThumbAspect <= 0f) {
                                            sharedThumbAspect = aspect
                                        }
                                    }
                                }
                                if (sharedDismissActive) {
                                    dismissOverlayReady = true
                                } else {
                                    sharedThumbReady = true
                                }
                            },
                            onError = {
                                if (sharedDismissActive) {
                                    dismissOverlayReady = true
                                } else {
                                    sharedThumbReady = true
                                    scope.launch { thumbRevealProgress.snapTo(1f) }
                                }
                            },
                            contentDescription = overlayPhoto.fileName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            // 顶部控制栏
            AnimatedVisibility(
                visible = chromeControlsVisible,
                enter = fadeIn(tween(120)) + slideInVertically(tween(120)) { -it },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { -it },
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                ViewerTopBar(
                    // 优先显示照片墙全局序号；缺失时回退到详情子列表序号。
                    currentIndex = photos
                        .getOrNull(pagerState.currentPage)
                        ?.uid
                        ?.let { uid -> displayIndexByUid[uid] }
                        ?: (pagerState.currentPage + 1),
                    totalCount = shownTotalCount,
                    photoName = photos.getOrNull(pagerState.currentPage)?.fileName ?: "",
                    onClose = animatedDismiss,
                    containerColor = chromeBarColor,
                    contentColor = chromeContentColor,
                    modifier = Modifier.statusBarsPadding()
                )
            }

            // 底部控制栏
            AnimatedVisibility(
                visible = chromeControlsVisible && !detailVisible,
                enter = fadeIn(tween(120)) + slideInVertically(tween(120)) { it },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { it },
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
                enter = fadeIn(tween(120)) + slideInVertically(tween(120)) { it },
                exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) { it },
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
                                    // 超过阈值：直接触发详情退场，使用与入场相反的共享元素回收动画。
                                    scope.launch {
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
        // 详情页恢复为直接显示大图（viewer/raw），不再显示缩略图。
        val modelData = buildViewerImageModel(photo, adminToken)
            ?: buildViewerThumbModel(photo, adminToken)
        val transformModifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offsetX
                translationY = offsetY + dismissOffsetY.value
            }
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(modelData)
                .allowHardware(false)
                .precision(Precision.INEXACT)
                .crossfade(false)
                .build(),
            onSuccess = { state ->
                val drawable = state.result.drawable
                sourceImageSize = IntSize(
                    width = drawable.intrinsicWidth.coerceAtLeast(0),
                    height = drawable.intrinsicHeight.coerceAtLeast(0)
                )
            },
            contentDescription = photo.fileName,
            contentScale = ContentScale.Fit,
            modifier = transformModifier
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

@Composable
private fun VideoPlayerUnified(
    photo: UnifiedPhotoItem,
    isActive: Boolean,
    onTap: () -> Unit,
    onSwipeUp: () -> Unit,
    adminToken: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val swipeUpThresholdPx = with(density) { 72.dp.toPx() }
    val videoModel = buildViewerVideoModel(photo, adminToken)
    var playerViewRef by remember(photo.uid) { mutableStateOf<PlayerView?>(null) }
    val player = remember(context, photo.uid, videoModel) {
        ExoPlayer.Builder(context).build().apply {
            playWhenReady = false
            if (!videoModel.isNullOrBlank()) {
                setMediaItem(MediaItem.fromUri(Uri.parse(videoModel)))
                prepare()
            }
        }
    }

    DisposableEffect(player) {
        onDispose {
            playerViewRef = null
            player.release()
        }
    }

    LaunchedEffect(isActive, player) {
        if (isActive) {
            // 当前页视频自动播放
            player.playWhenReady = true
            player.play()
        } else {
            // 非当前页暂停，避免后台继续出声
            if (player.isPlaying) {
                player.pause()
            }
            player.playWhenReady = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(photo.uid) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var drag = Offset.Zero
                    val tapSlop = viewConfiguration.touchSlop
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (!change.pressed) {
                            val dx = abs(drag.x)
                            val dy = abs(drag.y)
                            if (dx < tapSlop && dy < tapSlop) {
                                // 单击视频：显示播放器控制按钮（默认隐藏）。
                                playerViewRef?.showController()
                                onTap()
                            } else if (-drag.y > swipeUpThresholdPx && dy > dx * 1.2f) {
                                onSwipeUp()
                            }
                            break
                        }
                        if (change.positionChanged()) {
                            drag += change.positionChange()
                        }
                    }
                }
            }
    ) {
        if (videoModel.isNullOrBlank()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "当前视频无法播放",
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 14.sp
                )
            }
        } else {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    PlayerView(viewContext).apply {
                        // 进入视频详情后默认隐藏原生播放控件，避免覆盖画面。
                        useController = true
                        controllerAutoShow = false
                        controllerHideOnTouch = true
                        this.player = player
                        hideController()
                        playerViewRef = this
                    }
                },
                update = { playerView ->
                    playerView.player = player
                    playerViewRef = playerView
                }
            )
        }
    }
}

@Composable
private fun SharedOverlayLocalThumbnail(
    context: android.content.Context,
    localUri: String,
    thumbSizePx: Int,
    aspectRatio: Float? = null,
    contentDescription: String,
    onReady: (Int, Int) -> Unit,
    onError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val requestSize = remember(thumbSizePx, aspectRatio) {
        buildLocalThumbRequestSize(thumbSizePx, aspectRatio)
    }
    val uri = remember(localUri) { runCatching { Uri.parse(localUri) }.getOrNull() }
    var bitmap by remember(localUri, requestSize) { mutableStateOf<Bitmap?>(null) }
    var fallbackToAsync by remember(localUri, requestSize) { mutableStateOf(false) }
    var reportedReady by remember(localUri, requestSize) { mutableStateOf(false) }

    LaunchedEffect(uri, requestSize, fallbackToAsync) {
        if (bitmap != null || fallbackToAsync) return@LaunchedEffect
        val loaded = loadSharedOverlayLocalThumbnailBitmap(
            context = context,
            uri = uri,
            requestWidthPx = requestSize.widthPx,
            requestHeightPx = requestSize.heightPx
        )
        if (loaded != null) {
            bitmap = loaded
        } else {
            // 兜底：系统缩略图不可用时回退到 Coil 常规加载。
            fallbackToAsync = true
        }
    }

    LaunchedEffect(bitmap, reportedReady) {
        val readyBitmap = bitmap ?: return@LaunchedEffect
        if (reportedReady) return@LaunchedEffect
        reportedReady = true
        onReady(readyBitmap.width, readyBitmap.height)
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
        return
    }

    if (fallbackToAsync) {
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(localUri)
                .allowHardware(true)
                .crossfade(false)
                .precision(Precision.EXACT)
                .scale(Scale.FILL)
                .size(requestSize.widthPx, requestSize.heightPx)
                .memoryCacheKey(
                    buildThumbMemoryCacheKey(
                        model = "${localUri}@${requestSize.widthPx}x${requestSize.heightPx}",
                        sizePx = requestSize.widthPx
                    )
                )
                .build(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            onSuccess = { state ->
                if (!reportedReady) {
                    reportedReady = true
                    val drawable = state.result.drawable
                    onReady(drawable.intrinsicWidth, drawable.intrinsicHeight)
                }
            },
            onError = {
                if (!reportedReady) {
                    reportedReady = true
                    onError()
                }
            },
            modifier = modifier
        )
        return
    }

    Box(modifier = modifier)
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

private suspend fun loadSharedOverlayLocalThumbnailBitmap(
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
        // 系统若只返回固定小图，会导致末帧清晰度跳变，这里直接回退到 Coil 精确解码。
        if (bitmap.width < minAcceptWidthPx || bitmap.height < minAcceptHeightPx) {
            null
        } else {
            bitmap
        }
    }
}

private fun buildViewerImageModel(photo: UnifiedPhotoItem, adminToken: String?): String? {
    if (isVideoMedia(photo.mediaType)) {
        return buildViewerThumbModel(photo, adminToken)
    }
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

private fun buildViewerVideoModel(photo: UnifiedPhotoItem, adminToken: String?): String? {
    if (!photo.localUri.isNullOrBlank()) {
        return photo.localUri
    }
    if (photo.cloudPath.isNullOrBlank()) {
        return null
    }
    return if (adminToken.isNullOrBlank()) {
        ApiConfig.buildRawPhotoUrl(photo.cloudPath)
    } else {
        ApiConfig.buildAdminRawPhotoUrl(path = photo.cloudPath, token = adminToken)
    }
}

private fun lerpFloat(start: Float, end: Float, fraction: Float): Float {
    return start + (end - start) * fraction
}

/**
 * 线性插值矩形（窗口坐标系）。
 */
private fun lerpRect(start: Rect, end: Rect, fraction: Float): Rect {
    val t = fraction.coerceIn(0f, 1f)
    return Rect(
        left = lerpFloat(start.left, end.left, t),
        top = lerpFloat(start.top, end.top, t),
        right = lerpFloat(start.right, end.right, t),
        bottom = lerpFloat(start.bottom, end.bottom, t)
    )
}


/**
 * 计算图片在详情容器中的 Fit 矩形（与详情页 ContentScale.Fit 一致）。
 */
private fun computeFitRect(containerW: Float, containerH: Float, imageAspect: Float): Rect {
    val safeW = containerW.coerceAtLeast(1f)
    val safeH = containerH.coerceAtLeast(1f)
    val safeAspect = imageAspect.takeIf { it.isFinite() && it > 0f } ?: 1f
    val containerAspect = safeW / safeH
    return if (safeAspect >= containerAspect) {
        val height = safeW / safeAspect
        val top = (safeH - height) / 2f
        Rect(left = 0f, top = top, right = safeW, bottom = top + height)
    } else {
        val width = safeH * safeAspect
        val left = (safeW - width) / 2f
        Rect(left = left, top = 0f, right = left + width, bottom = safeH)
    }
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

/**
 * 缩略图内存缓存 key：
 * 统一网格/共享浮层/详情 thumb 的 key，减少重复解码导致的首帧空白与闪动。
 */
private fun buildThumbMemoryCacheKey(model: String, sizePx: Int): String {
    return "thumb:$sizePx:$model"
}

// ===== 动画配置 =====

private const val MIN_SCALE = 1f
private const val MAX_SCALE = 5f
private const val DOUBLE_TAP_SCALE = 2.5f
// 共享元素放大时长。
private const val SharedElementGrowDurationMs = 220
// 共享元素回收时长。
private const val SharedElementShrinkDurationMs = SharedElementGrowDurationMs
private const val SharedThumbFallbackTimeoutMs = 520
// 本地共享层缩略图取样倍率：与照片墙本地缩略图策略保持一致。
private const val LocalOverlayThumbOversampleFactor = 1.35f
// 系统缩略图最低可接受清晰度比例，低于该比例时回退到 Coil 精确解码。
private const val LocalThumbMinAcceptRatio = 0.85f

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
                    text = "媒体详细信息",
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

                val width = meta?.width ?: photo?.width
                val height = meta?.height ?: photo?.height
                val resolution = if (width != null && height != null) {
                    "$width x $height"
                } else {
                    null
                }
                val mediaType = meta?.mediaType ?: photo?.mediaType
                val camera = listOfNotNull(meta?.make, meta?.model)
                    .joinToString(" ")
                    .ifBlank { null }
                val location = if (meta?.latitude != null && meta.longitude != null) {
                    "${String.format("%.6f", meta.latitude)}, ${String.format("%.6f", meta.longitude)}"
                } else {
                    null
                }
                val durationText = formatMediaDuration(meta?.durationMs ?: photo?.durationMs)

                MetaRow("文件名", meta?.fileName ?: photo?.fileName, contentColor)
                MetaRow("媒体类型", mediaTypeLabel(mediaType), contentColor)
                MetaRow("拍摄时间", meta?.dateTimeOriginal ?: photo?.let { formatPhotoDate(it.modifiedTs) }, contentColor)
                MetaRow("文件大小", meta?.fileSize?.let { formatFileSize(it) } ?: photo?.let { formatFileSize(it.fileSize) }, contentColor)
                MetaRow("分辨率", resolution, contentColor)
                MetaRow("时长", durationText, contentColor)
                MetaRow("视频编码", meta?.videoCodec, contentColor)
                MetaRow("音频编码", meta?.audioCodec, contentColor)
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
    val duration = formatMediaDuration(photo.durationMs)
    val media = mediaTypeLabel(photo.mediaType)
    return if (!duration.isNullOrBlank()) {
        "$media · $date · $size · $duration"
    } else {
        "$media · $date · $size"
    }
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

private fun mediaTypeLabel(mediaType: String?): String? {
    return when {
        mediaType.equals("video", ignoreCase = true) -> "视频"
        mediaType.equals("image", ignoreCase = true) -> "图片"
        mediaType.isNullOrBlank() -> null
        else -> mediaType
    }
}

private fun formatMediaDuration(durationMs: Long?): String? {
    val value = durationMs?.takeIf { it > 0L } ?: return null
    val totalSeconds = value / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}

private fun isVideoMedia(mediaType: String?): Boolean {
    return mediaType.equals("video", ignoreCase = true)
}
