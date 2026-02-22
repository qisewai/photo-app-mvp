package com.example.photoapp.ui

import android.Manifest
import android.app.Application
import android.content.ContentUris
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.photoapp.data.backup.BackupScheduler
import com.example.photoapp.data.api.ApiConfig
import com.example.photoapp.data.local.AuthDataStore
import com.example.photoapp.data.local.BackupDataStore
import com.example.photoapp.data.model.*
import com.example.photoapp.data.repository.ApiException
import com.example.photoapp.data.repository.PhotoRepository
import com.example.photoapp.data.repository.Result
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 照片分组模式
 */
enum class GroupMode(val label: String) {
    NONE("不分组"),
    DAY("按天"),
    WEEK("按周"),
    MONTH("按月"),
    YEAR("按年")
}

/**
 * 媒体筛选模式
 */
enum class MediaFilter(val label: String) {
    ALL("全部"),
    IMAGE("图片"),
    VIDEO("视频")
}

/**
 * 标签来源筛选
 */
enum class TagSourceFilter(val label: String, val apiValue: String?) {
    ALL("全部", null),
    MANUAL("手动", "manual"),
    LOCATION("地名", "location")
}

/**
 * 照片 UI 状态
 */
data class PhotoUiState(
    // 启动阶段是否已完成本地登录态恢复
    val authInitialized: Boolean = false,
    val loading: Boolean = false,
    val pullRefreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val galleryPhotos: List<UnifiedPhotoItem> = emptyList(), // 图库统一照片流（本地+云端）
    val galleryIndexItems: List<GalleryIndexItem> = emptyList(), // 图库全量索引（本地+云端）
    val cloudIndexTotalPhotos: Int = 0, // 云端全量照片总数（用于 anchor_index 边界）
    val message: String = "",
    val serverUrl: String = ApiConfig.getBaseUrl().removeSuffix("/"),
    val pageSize: Int = 60,
    val nextPage: Int = 1,
    val prevPage: Int = 0, // 上一页页码（用于向“更新”方向补页）
    val hasMore: Boolean = true,
    val hasMoreNewer: Boolean = false, // 是否还能向“更新”方向加载
    val timelineMinDay: String? = null, // 云端时间轴最早日期（yyyy-MM-dd）
    val timelineMaxDay: String? = null, // 云端时间轴最晚日期（yyyy-MM-dd）
    val timelineDays: List<PhotoTimelineDayItem> = emptyList(), // 云端有照片的日期桶
    val timelineTotalPhotos: Int = 0, // 云端总照片数（用于滑块按“全量照片进度”定位）
    val unifiedTimelineDays: List<UnifiedTimelineDaySlot> = emptyList(), // 连续日期槽位（本地+云端）
    val unifiedTimelineTotalPhotos: Int = 0, // 合流索引照片总数（不去重）
    val timelineSeeking: Boolean = false, // 滑块定位中：禁用自动分页，防止回弹
    val timelineSeekTargetDay: String? = null, // 当前滑块定位目标日期
    val pendingSeekCloudPhotoId: Long? = null, // 待定位的云端照片 ID（用于跳转后精确滚到目标图）
    val groupMode: GroupMode = GroupMode.DAY,
    val mediaFilter: MediaFilter = MediaFilter.ALL,
    val searchKeyword: String = "",
    val searchSelectedTags: List<String> = emptyList(),
    val searchTagSuggestions: List<TagItem> = emptyList(),
    val searchTagSourceFilter: TagSourceFilter = TagSourceFilter.ALL,
    val searchLoading: Boolean = false,
    val searchResults: List<UnifiedPhotoItem> = emptyList(),
    val searchMessage: String = "",
    // 相册（按文件夹）浏览状态
    val albumLoading: Boolean = false,
    val albumLoadingMore: Boolean = false,
    val albumRoots: List<AlbumRootItem> = emptyList(),
    val selectedAlbumRootId: Long? = null,
    val albumCurrentFolder: String = "",
    val albumParentFolder: String? = null,
    val albumBreadcrumbs: List<AlbumBreadcrumbItem> = emptyList(),
    val albumChildren: List<AlbumChildFolderItem> = emptyList(),
    val albumPhotos: List<UnifiedPhotoItem> = emptyList(),
    val albumNextPage: Int = 1,
    val albumHasMore: Boolean = true,
    // 新增：管理员相关状态
    val isLoggedIn: Boolean = false,
    val authToken: String? = null,
    val currentUser: AdminMeResponse? = null,
    val scanJobs: List<ScanJobItem> = emptyList(),
    val scanStarting: Boolean = false,
    val roots: List<RootItem> = emptyList(),
    val scanSettings: ScanSettingResponse? = null,
    val backupStatus: BackupStatusResponse? = null,
    val backupBuckets: List<BackupBucketItem> = emptyList(),
    val selectedBackupBucketIds: Set<String> = emptySet(),
    val autoBackupEnabled: Boolean = false,
    val backupLastRunAt: Long? = null,
    val backupLastMessage: String = "",
    val backupRunning: Boolean = false,
    val backupCurrentFile: String = "",
    val backupUploadedCount: Int = 0,
    val backupTotalCount: Int = 0,
    val backupFailedCount: Int = 0,
    val backupUploadedBytes: Long = 0L,
    val backupSpeedBytesPerSec: Long = 0L
)

/**
 * 照片 ViewModel - 完整后端适配
 */
class PhotoViewModel(
    application: Application
) : AndroidViewModel(application) {
    // 云端按天索引缓存条目：用于日期合流与占位索引映射。
    private data class CloudDayBucket(
        val count: Int, // 当天云端照片数
        val startIndex: Long? // 当天云端首张全局索引（0=最新）
    )

    // 页面请求方向：用于同一 fetch 方法处理“重置/向旧分页/向新分页/按日期跳转”。
    private enum class PageLoadDirection {
        RESET,
        OLDER,
        NEWER,
        SEEK
    }

    // 认证持久化：保存 token、用户信息与服务器地址
    private val authDataStore = AuthDataStore(application)
    // 备份配置持久化：保存目录选择、增量检查点与最近结果
    private val backupDataStore = BackupDataStore(application)
    // 数据仓库：统一封装 API 调用与错误处理
    private val repository = PhotoRepository()
    // 云端照片缓存：分页拉取后累积
    private val cloudPhotoCache = mutableListOf<PhotoItem>()
    // 云端全量轻量索引缓存：用于构建稳定滑块坐标系
    private val cloudIndexCache = mutableListOf<PhotoItem>()
    // 云端按天计数缓存：用于构建连续日期滑块
    private val cloudDayCountCache = linkedMapOf<String, CloudDayBucket>()
    // 云端照片全局序号：0=最新。用于滑块被动跟随时精确定位，避免按“日期桶起点”回弹。
    private val cloudGlobalIndexById = linkedMapOf<Long, Long>()
    // 已完成加载的全局索引区间（含端点），用于按需加载去重。
    private val loadedCloudRanges = mutableListOf<LongRange>()
    // 正在请求中的全局索引区间（含端点），用于避免重复并发请求。
    private val inflightCloudRanges = mutableListOf<LongRange>()
    // 本地照片缓存：每次 refresh 重建
    private val localPhotoCache = mutableListOf<LocalPhotoItem>()
    // 图库请求版本号：用于让新的跳转/分页请求覆盖旧请求，避免结果乱序回写。
    private var galleryRequestVersion: Long = 0L
    // 云端窗口回包后延迟合并 UI，避免高频回包引发频繁全量重建。
    private var galleryRebuildJob: Job? = null
    // 可见区请求后的扩窗预取任务：新的可见区到来时取消旧任务，避免重复预取。
    private var cloudWindowPrefetchJob: Job? = null
    // 累积的云端总数提示，批量回写到 UI 状态。
    private var pendingCloudTotalHint: Int = 0
    // 云端窗口接口可用性：null=未知，true=可用，false=回退 legacy 分页。
    private var supportsWindowApi: Boolean? = null
    // 备份状态轮询任务：用于设置页实时显示上传进度。
    private var backupProgressJob: Job? = null
    // 扫描状态轮询任务：用于设置页实时显示目录与当前任务。
    private var scanProgressJob: Job? = null
    // 搜索标签建议任务：用于输入防抖请求。
    private var searchSuggestionJob: Job? = null
    // 搜索结果任务：用于切换条件时取消旧请求。
    private var searchQueryJob: Job? = null

    companion object {
        // 单次窗口请求上限：控制中低端机回包处理峰值，避免一次回包过大导致掉帧。
        private const val MAX_WINDOW_REQUEST_SIZE = 180
        // 多个窗口连续返回时，合并一次 UI 重建。
        private const val GALLERY_REBUILD_DEBOUNCE_MS = 90L
        // 先加载可见区后，再向上下各扩 4 页做预取。
        private const val WINDOW_PREFETCH_PAGES_EACH_SIDE = 4
        // 轻微延迟扩窗请求，优先保障当前屏幕缩略图先发起。
        private const val WINDOW_PREFETCH_DELAY_MS = 100L
        // 扩窗前轮询可见区是否已完成加载：轮询步长与最长等待时长。
        private const val WINDOW_PREFETCH_WAIT_STEP_MS = 40L
        private const val WINDOW_PREFETCH_MAX_WAIT_MS = 520L
        // 扫描页实时刷新间隔。
        private const val SCAN_MONITOR_INTERVAL_MS = 2_000L
    }

    var uiState by mutableStateOf(PhotoUiState())
        private set

    init {
        viewModelScope.launch {
            restorePersistedState()
            restoreBackupLocalState()
            refreshBackupRunningState()
            ensurePeriodicBackupRegistration()
            startBackupProgressMonitor()
            // 标记登录态恢复流程已完成，UI 可决定进入主界面或登录页。
            uiState = uiState.copy(authInitialized = true)
            refresh()
        }
    }

    // ==================== 服务器设置 ====================

    fun updateServerUrl(rawUrl: String) {
        val normalized = ApiConfig.setBaseUrl(rawUrl)
        uiState = uiState.copy(
            serverUrl = normalized.removeSuffix("/"),
            message = "后端地址已更新为：${normalized.removeSuffix("/")}"
        )
        viewModelScope.launch {
            authDataStore.saveServerUrl(normalized)
        }
        if (uiState.isLoggedIn) {
            refresh()
        }
    }

    // ==================== 照片浏览 ====================

    fun changeGroupMode(mode: GroupMode) {
        uiState = uiState.copy(groupMode = mode)
    }

    fun changeMediaFilter(filter: MediaFilter) {
        uiState = uiState.copy(mediaFilter = filter)
    }

    fun updateSearchKeyword(keyword: String) {
        uiState = uiState.copy(searchKeyword = keyword)
        loadSearchTagSuggestionsDebounced()
    }

    fun addSearchTag(rawTag: String) {
        val normalized = normalizeSearchTag(rawTag) ?: return
        val nextTags = (uiState.searchSelectedTags + normalized).distinct()
        uiState = uiState.copy(
            searchSelectedTags = nextTags,
            searchKeyword = "",
            searchTagSuggestions = emptyList(),
            searchMessage = ""
        )
        executeTagSearch()
    }

    fun removeSearchTag(rawTag: String) {
        val normalized = normalizeSearchTag(rawTag) ?: return
        val nextTags = uiState.searchSelectedTags.filterNot { it == normalized }
        uiState = uiState.copy(
            searchSelectedTags = nextTags,
            searchMessage = ""
        )
        if (nextTags.isEmpty()) {
            searchQueryJob?.cancel()
            uiState = uiState.copy(
                searchLoading = false,
                searchResults = emptyList(),
                searchMessage = "请输入标签开始搜索"
            )
        } else {
            executeTagSearch()
        }
    }

    fun clearSearchTags() {
        searchQueryJob?.cancel()
        uiState = uiState.copy(
            searchKeyword = "",
            searchSelectedTags = emptyList(),
            searchTagSuggestions = emptyList(),
            searchLoading = false,
            searchResults = emptyList(),
            searchMessage = "请输入标签开始搜索"
        )
    }

    fun changeSearchTagSourceFilter(filter: TagSourceFilter) {
        if (uiState.searchTagSourceFilter == filter) return
        uiState = uiState.copy(searchTagSourceFilter = filter)
        if (uiState.searchKeyword.isNotBlank()) {
            loadSearchTagSuggestionsDebounced()
        } else {
            uiState = uiState.copy(searchTagSuggestions = emptyList())
        }
        if (uiState.searchSelectedTags.isNotEmpty()) {
            executeTagSearch()
        }
    }

    private fun loadSearchTagSuggestionsDebounced() {
        val keyword = uiState.searchKeyword.trim()
        searchSuggestionJob?.cancel()
        if (keyword.isBlank()) {
            uiState = uiState.copy(searchTagSuggestions = emptyList())
            return
        }
        val token = uiState.authToken ?: return
        val source = uiState.searchTagSourceFilter.apiValue
        searchSuggestionJob = viewModelScope.launch {
            delay(300)
            when (
                val result = repository.adminListTags(
                    token = token,
                    q = keyword,
                    source = source,
                    limit = 30,
                    offset = 0
                )
            ) {
                is Result.Success -> {
                    uiState = uiState.copy(searchTagSuggestions = result.data)
                }

                is Result.Error -> {
                    if (result.exception is ApiException.Unauthorized) {
                        clearAuthState("登录状态已失效，请重新登录")
                        return@launch
                    }
                    uiState = uiState.copy(searchTagSuggestions = emptyList())
                }
            }
        }
    }

    fun executeTagSearch() {
        val selectedTags = uiState.searchSelectedTags
        if (selectedTags.isEmpty()) {
            uiState = uiState.copy(
                searchLoading = false,
                searchResults = emptyList(),
                searchMessage = "请输入标签开始搜索"
            )
            return
        }

        val token = requireAuthToken() ?: return
        val source = uiState.searchTagSourceFilter.apiValue
        searchQueryJob?.cancel()
        searchQueryJob = viewModelScope.launch {
            uiState = uiState.copy(
                searchLoading = true,
                searchMessage = "",
                searchResults = emptyList()
            )
            val resultPhotos = mutableListOf<UnifiedPhotoItem>()
            val pageSize = 120
            var page = 1
            var hasMore = true
            while (isActive && hasMore && page <= 20) {
                when (
                    val result = repository.adminListPhotos(
                        token = token,
                        page = page,
                        pageSize = pageSize,
                        tags = selectedTags,
                        tagMatch = "all",
                        tagSource = source
                    )
                ) {
                    is Result.Success -> {
                        val items = result.data.items
                        resultPhotos.addAll(items.map { photo ->
                            mapCloudPhotoToUnified(photo, "search-cloud")
                        })
                        hasMore = items.size >= pageSize
                        page += 1
                    }

                    is Result.Error -> {
                        if (result.exception is ApiException.Unauthorized) {
                            clearAuthState("登录状态已失效，请重新登录")
                            return@launch
                        }
                        uiState = uiState.copy(
                            searchLoading = false,
                            searchResults = emptyList(),
                            searchMessage = "搜索失败: ${result.exception.message}"
                        )
                        return@launch
                    }
                }
            }

            val deduped = resultPhotos
                .associateBy { it.cloudPhotoId ?: it.uid.hashCode().toLong() }
                .values
                .sortedWith(
                    compareByDescending<UnifiedPhotoItem> { it.modifiedTs }
                        .thenBy { it.uid }
                )
            uiState = uiState.copy(
                searchLoading = false,
                searchResults = deduped,
                searchMessage = if (deduped.isEmpty()) "当前标签下没有匹配结果" else ""
            )
        }
    }

    private fun normalizeSearchTag(rawTag: String): String? {
        val trimmed = rawTag.trim()
        if (trimmed.isEmpty()) return null
        return trimmed
    }

    fun refresh() {
        refresh(isPullRefresh = false)
    }

    fun refresh(isPullRefresh: Boolean) {
        if (uiState.loading) return
        if (!uiState.isLoggedIn) {
            galleryRebuildJob?.cancel()
            cloudWindowPrefetchJob?.cancel()
            pendingCloudTotalHint = 0
            cloudPhotoCache.clear()
            cloudIndexCache.clear()
            cloudDayCountCache.clear()
            cloudGlobalIndexById.clear()
            loadedCloudRanges.clear()
            inflightCloudRanges.clear()
            localPhotoCache.clear()
            uiState = uiState.copy(
                loading = false,
                pullRefreshing = false,
                loadingMore = false,
                galleryPhotos = emptyList(),
                galleryIndexItems = emptyList(),
                cloudIndexTotalPhotos = 0,
                nextPage = 1,
                prevPage = 0,
                hasMore = true,
                hasMoreNewer = false,
                timelineMinDay = null,
                timelineMaxDay = null,
                timelineDays = emptyList(),
                timelineTotalPhotos = 0,
                unifiedTimelineDays = emptyList(),
                unifiedTimelineTotalPhotos = 0,
                timelineSeeking = false,
                timelineSeekTargetDay = null,
                pendingSeekCloudPhotoId = null,
                message = "请先登录后查看图库"
            )
            return
        }

        uiState = if (isPullRefresh && uiState.galleryPhotos.isNotEmpty()) {
            // 下拉刷新：保留当前网格，显示下拉刷新动画。
            uiState.copy(
                loading = false,
                pullRefreshing = true,
                loadingMore = false,
                timelineSeeking = false,
                timelineSeekTargetDay = null,
                pendingSeekCloudPhotoId = null,
                message = ""
            )
        } else {
            uiState.copy(
                loading = true,
                pullRefreshing = false,
                loadingMore = false,
                galleryPhotos = emptyList(),
                galleryIndexItems = emptyList(),
                cloudIndexTotalPhotos = 0,
                nextPage = 1,
                prevPage = 0,
                hasMore = false,
                hasMoreNewer = false,
                timelineSeeking = false,
                timelineSeekTargetDay = null,
                pendingSeekCloudPhotoId = null,
                message = ""
            )
        }
        viewModelScope.launch {
            galleryRebuildJob?.cancel()
            cloudWindowPrefetchJob?.cancel()
            pendingCloudTotalHint = 0
            supportsWindowApi = null
            // 以索引为准重建：刷新时清空云端窗口缓存，后续由可见区间按需补齐。
            cloudPhotoCache.clear()
            cloudGlobalIndexById.clear()
            loadedCloudRanges.clear()
            inflightCloudRanges.clear()
            refreshLocalGalleryCache()
            refreshCloudDayIndexCache()
            if (!uiState.isLoggedIn) return@launch
            rebuildUnifiedTimelineDays()
            val hasCloudTimeline = uiState.timelineTotalPhotos > 0 || cloudDayCountCache.isNotEmpty()
            if (!hasCloudTimeline) {
                // 兼容旧后端：时间轴接口不可用时，至少先拉一页，避免图库完全空白。
                fetchPage(
                    page = 1,
                    initialLoad = !isPullRefresh,
                    resetCache = true,
                    direction = PageLoadDirection.RESET
                )
                return@launch
            }
            val cloudSlotsWithIndex = uiState.unifiedTimelineDays
                .asSequence()
                .filter { slot ->
                    slot.cloudCount > 0 && slot.cloudStartIndex != null
                }
                .toList()
            if (cloudSlotsWithIndex.isEmpty()) {
                // 时间轴有数据但缺少可定位索引时，回退旧分页以保证首屏可见。
                fetchPage(
                    page = 1,
                    initialLoad = !isPullRefresh,
                    resetCache = true,
                    direction = PageLoadDirection.RESET
                )
                return@launch
            }
            uiState = uiState.copy(
                loading = false,
                pullRefreshing = false,
                loadingMore = false,
                galleryPhotos = buildUnifiedGalleryPhotos(),
                timelineSeeking = false,
                timelineSeekTargetDay = null,
                pendingSeekCloudPhotoId = null,
                message = ""
            )
            val firstCloudSlot = cloudSlotsWithIndex.first()
            val startIndex = firstCloudSlot.cloudStartIndex ?: return@launch
            val preloadCount = minOf(
                firstCloudSlot.cloudCount.coerceAtLeast(1),
                uiState.pageSize.coerceAtLeast(1) * 2
            )
            // 首屏主动预取，避免依赖可见区回调才能触发首次云端加载。
            ensureCloudWindowForRange(
                startIndex = startIndex,
                endIndex = startIndex + preloadCount.toLong() - 1L
            )
            // 保底：窗口链路异常时，回退到传统首页请求，避免图库一直空白。
            scheduleInitialCloudBootstrapFallback(isPullRefresh)
        }
    }

    /**
     * 首屏保底加载：
     * - 目标：当 day-index/窗口链路没有及时产出照片时，自动回退一页列表，避免“Web 有图、App 空白”。
     * - 触发条件：当前无任何可见照片、云端总量>0、且没有进行中的窗口请求。
     */
    private fun scheduleInitialCloudBootstrapFallback(isPullRefresh: Boolean) {
        viewModelScope.launch {
            delay(1200)
            if (!uiState.isLoggedIn) return@launch
            if (uiState.loading || uiState.pullRefreshing) return@launch
            if (uiState.galleryPhotos.isNotEmpty()) return@launch

            val cloudTotal = uiState.timelineTotalPhotos.coerceAtLeast(uiState.cloudIndexTotalPhotos)
            if (cloudTotal <= 0) return@launch
            if (inflightCloudRanges.isNotEmpty()) return@launch

            if (cloudPhotoCache.isNotEmpty()) {
                uiState = uiState.copy(galleryPhotos = buildUnifiedGalleryPhotos())
                return@launch
            }

            fetchPage(
                page = 1,
                initialLoad = !isPullRefresh,
                resetCache = true,
                direction = PageLoadDirection.RESET
            )
        }
    }

    fun loadNextPage() {
        // 已切换为“按可见区域按需加载”，这里保留空实现兼容旧调用点。
    }

    fun loadPreviousPage() {
        // 已切换为“按可见区域按需加载”，这里保留空实现兼容旧调用点。
    }

    fun seekToDay(day: String) {
        if (!uiState.isLoggedIn) return
        if (uiState.loading || uiState.pullRefreshing) return
        if (day.isBlank()) return

        uiState = uiState.copy(
            timelineSeeking = false,
            timelineSeekTargetDay = day,
            message = ""
        )
        val daySlot = uiState.unifiedTimelineDays.firstOrNull { it.day == day } ?: return
        val startIndex = daySlot.cloudStartIndex ?: return
        val cloudCount = daySlot.cloudCount.coerceAtLeast(0)
        if (cloudCount <= 0) return
        ensureCloudWindowForRange(
            startIndex = startIndex,
            endIndex = startIndex + cloudCount - 1
        )
    }

    /**
     * 根据当前可见云端索引区间触发按需加载。
     */
    fun ensureCloudWindowForRange(startIndex: Long, endIndex: Long) {
        if (!uiState.isLoggedIn) return
        if (uiState.loading || uiState.pullRefreshing) return
        val total = uiState.timelineTotalPhotos.coerceAtLeast(uiState.cloudIndexTotalPhotos)
        if (total <= 0) return

        val safeStart = startIndex.coerceIn(0L, (total - 1).toLong())
        val safeEnd = endIndex.coerceIn(0L, (total - 1).toLong())
        val normalizedStart = minOf(safeStart, safeEnd)
        val normalizedEnd = maxOf(safeStart, safeEnd)
        val visibleRange = normalizedStart..normalizedEnd

        // 第一优先级：先请求当前可见区，确保屏幕内缩略图优先加载。
        requestCloudWindowRange(visibleRange)

        // 第二优先级：延迟扩窗预取，提升停滚后的连续浏览体验。
        val prefetch = (uiState.pageSize.coerceAtLeast(1) * WINDOW_PREFETCH_PAGES_EACH_SIDE).toLong()
        val requestStart = (normalizedStart - prefetch).coerceAtLeast(0L)
        val requestEnd = (normalizedEnd + prefetch).coerceAtMost((total - 1).toLong())
        val expandedRange = requestStart..requestEnd
        if (expandedRange == visibleRange) return

        cloudWindowPrefetchJob?.cancel()
        cloudWindowPrefetchJob = viewModelScope.launch {
            delay(WINDOW_PREFETCH_DELAY_MS)
            if (!uiState.isLoggedIn || uiState.loading || uiState.pullRefreshing) return@launch
            // 优先确保可见区先落库；若可见区仍在请求中，则短暂等待，避免扩窗和首屏可见争抢并发。
            var waitedMs = 0L
            while (
                waitedMs < WINDOW_PREFETCH_MAX_WAIT_MS &&
                !isRangeFullyLoaded(visibleRange) &&
                hasInflightOverlap(visibleRange)
            ) {
                delay(WINDOW_PREFETCH_WAIT_STEP_MS)
                waitedMs += WINDOW_PREFETCH_WAIT_STEP_MS
                if (!uiState.isLoggedIn || uiState.loading || uiState.pullRefreshing) return@launch
            }
            requestCloudWindowRange(expandedRange)
        }
    }

    private fun requestCloudWindowRange(range: LongRange) {
        if (range.isEmpty()) return
        val covered = mutableListOf<LongRange>().apply {
            addAll(loadedCloudRanges)
            addAll(inflightCloudRanges)
        }
        val missingRanges = subtractCoveredRanges(range, covered)
        if (missingRanges.isEmpty()) return
        val mergedMissingRanges = mergeRanges(missingRanges)
        val requestRanges = splitRanges(mergedMissingRanges, MAX_WINDOW_REQUEST_SIZE)
        if (requestRanges.isEmpty()) return

        val token = uiState.authToken ?: return
        requestRanges.forEach { missing ->
            val start = missing.first.toInt()
            val limit = (missing.last - missing.first + 1L).coerceAtLeast(1L).toInt()
            inflightCloudRanges.add(missing)
            viewModelScope.launch {
                val useWindowApi = supportsWindowApi != false
                val result = if (useWindowApi) {
                    repository.adminPhotosWindow(token, start = start, limit = limit)
                } else {
                    loadCloudWindowRangeByLegacyPaging(token, missing)
                }
                when (result) {
                    is Result.Success -> {
                        if (useWindowApi) {
                            supportsWindowApi = true
                        }
                        inflightCloudRanges.remove(missing)
                        appendCloudWindow(result.data)
                        // 以实际返回窗口标记已加载区间，避免末尾越界导致覆盖不准。
                        val loadedRange = if (result.data.items.isEmpty()) {
                            result.data.start.toLong()..result.data.start.toLong()
                        } else {
                            val first = result.data.items.first().globalIndex
                            val last = result.data.items.last().globalIndex
                            minOf(first, last)..maxOf(first, last)
                        }
                        addRange(loadedCloudRanges, loadedRange)
                        scheduleGalleryRebuild(result.data.total)
                    }

                    is Result.Error -> {
                        if (
                            useWindowApi &&
                            (result.exception is ApiException.NotFound || result.exception is ApiException.BadRequest)
                        ) {
                            // 兼容旧后端：窗口接口不存在时回退到 admin/photos 分页映射。
                            supportsWindowApi = false
                            when (val legacy = loadCloudWindowRangeByLegacyPaging(token, missing)) {
                                is Result.Success -> {
                                    inflightCloudRanges.remove(missing)
                                    appendCloudWindow(legacy.data)
                                    val loadedRange = if (legacy.data.items.isEmpty()) {
                                        legacy.data.start.toLong()..legacy.data.start.toLong()
                                    } else {
                                        val first = legacy.data.items.first().globalIndex
                                        val last = legacy.data.items.last().globalIndex
                                        minOf(first, last)..maxOf(first, last)
                                    }
                                    addRange(loadedCloudRanges, loadedRange)
                                    scheduleGalleryRebuild(legacy.data.total)
                                }

                                is Result.Error -> {
                                    inflightCloudRanges.remove(missing)
                                    if (legacy.exception is ApiException.Unauthorized) {
                                        clearAuthState("登录状态已失效，请重新登录")
                                        return@launch
                                    }
                                    uiState = uiState.copy(
                                        loading = false,
                                        pullRefreshing = false,
                                        loadingMore = false,
                                        message = "云端窗口加载失败: ${legacy.exception.message}"
                                    )
                                }
                            }
                            return@launch
                        }
                        inflightCloudRanges.remove(missing)
                        if (result.exception is ApiException.Unauthorized) {
                            clearAuthState("登录状态已失效，请重新登录")
                            return@launch
                        }
                        uiState = uiState.copy(
                            loading = false,
                            pullRefreshing = false,
                            loadingMore = false,
                            message = "云端窗口加载失败: ${result.exception.message}"
                        )
                    }
                }
            }
        }
    }

    /**
     * 旧后端兼容：用 admin/photos 分页结果映射成“全局索引窗口”。
     */
    private suspend fun loadCloudWindowRangeByLegacyPaging(
        token: String,
        range: LongRange
    ): Result<PhotoWindowResponse> {
        if (range.isEmpty()) {
            return Result.Success(
                PhotoWindowResponse(
                    start = range.first.toInt(),
                    limit = 0,
                    total = uiState.cloudIndexTotalPhotos.coerceAtLeast(uiState.timelineTotalPhotos),
                    items = emptyList()
                )
            )
        }

        val pageSize = uiState.pageSize.coerceAtLeast(1)
        val firstPage = (range.first / pageSize.toLong()).toInt() + 1
        val lastPage = (range.last / pageSize.toLong()).toInt() + 1
        val out = mutableListOf<PhotoWindowItem>()

        for (page in firstPage..lastPage) {
            when (val pageResult = repository.adminListPhotos(token, page = page, pageSize = pageSize)) {
                is Result.Success -> {
                    val pageStartIndex = (page - 1).toLong() * pageSize.toLong()
                    pageResult.data.items.forEachIndexed { offset, item ->
                        val globalIndex = pageStartIndex + offset.toLong()
                        if (globalIndex in range.first..range.last) {
                            out.add(
                                PhotoWindowItem(
                                    globalIndex = globalIndex,
                                    id = item.id,
                                    fileName = item.fileName,
                                    fileSize = item.fileSize,
                                    modifiedTs = item.modifiedTs,
                                    path = item.path,
                                    mediaType = item.mediaType,
                                    durationMs = item.durationMs,
                                    width = item.width,
                                    height = item.height
                                )
                            )
                        }
                    }
                }

                is Result.Error -> {
                    return Result.Error(pageResult.exception)
                }
            }
        }

        val totalHint = maxOf(
            uiState.cloudIndexTotalPhotos.coerceAtLeast(0),
            uiState.timelineTotalPhotos.coerceAtLeast(0),
            ((lastPage + 1) * pageSize)
        )
        return Result.Success(
            PhotoWindowResponse(
                start = range.first.toInt(),
                limit = (range.last - range.first + 1L).toInt().coerceAtLeast(0),
                total = totalHint,
                items = out.sortedBy { it.globalIndex }
            )
        )
    }

    /**
     * 合并多次窗口回包，降低滚动期全量重建频率。
     */
    private fun scheduleGalleryRebuild(totalHint: Int? = null) {
        if (totalHint != null) {
            pendingCloudTotalHint = maxOf(pendingCloudTotalHint, totalHint.coerceAtLeast(0))
        }
        galleryRebuildJob?.cancel()
        galleryRebuildJob = viewModelScope.launch {
            delay(GALLERY_REBUILD_DEBOUNCE_MS)
            val nextTotal = maxOf(uiState.cloudIndexTotalPhotos, pendingCloudTotalHint)
            pendingCloudTotalHint = 0
            uiState = uiState.copy(
                cloudIndexTotalPhotos = nextTotal,
                loading = false,
                pullRefreshing = false,
                loadingMore = false,
                galleryPhotos = buildUnifiedGalleryPhotos(),
                message = ""
            )
        }
    }

    /**
     * 按“全局照片序号”跳转（0=最新，越大越旧）。
     * 用于右侧滑块：滑块范围代表全量照片进度，而不是连续日期范围。
     */
    fun seekToIndex(index: Int) {
        if (!uiState.isLoggedIn) return
        if (uiState.loading || uiState.pullRefreshing) return
        val total = if (uiState.cloudIndexTotalPhotos > 0) {
            uiState.cloudIndexTotalPhotos
        } else {
            uiState.unifiedTimelineTotalPhotos
        }
        if (total <= 0) return

        val safeIndex = index.coerceIn(0, total - 1)
        uiState = uiState.copy(
            timelineSeeking = false,
            timelineSeekTargetDay = null,
            message = ""
        )
        ensureCloudWindowForRange(startIndex = safeIndex.toLong(), endIndex = safeIndex.toLong())
    }

    /**
     * 消费一次性的“定位到目标照片”请求，防止重复滚动。
     */
    fun consumePendingSeekCloudPhoto() {
        if (uiState.pendingSeekCloudPhotoId != null) {
            uiState = uiState.copy(
                pendingSeekCloudPhotoId = null,
                timelineSeeking = false,
                timelineSeekTargetDay = null
            )
        }
    }

    private fun estimateAnchorPageByUnifiedDays(day: String): Int {
        val pageSize = uiState.pageSize.coerceAtLeast(1)
        if (uiState.unifiedTimelineDays.isEmpty()) return 1
        // 连续日期槽位按“最新->最旧”，按天累加总量估算锚点页。
        val newerCount = uiState.unifiedTimelineDays
            .asSequence()
            .filter { it.day > day }
            .sumOf { it.totalCount.coerceAtLeast(0) }
        return (newerCount / pageSize) + 1
    }

    private suspend fun refreshCloudDayIndexCache() {
        val token = uiState.authToken ?: return
        cloudDayCountCache.clear()
        when (val result = repository.adminPhotosDayIndex(token)) {
            is Result.Success -> {
                // 兼容旧后端：若 day-index 接口已存在但未返回 start_index，则客户端按“最新->最旧”补算。
                val startIndexMap = buildDayStartIndexMap(
                    result.data.days.map { dayItem ->
                        PhotoTimelineDayItem(
                            day = dayItem.day,
                            count = dayItem.count,
                            startIndex = dayItem.startIndex
                        )
                    }
                )
                result.data.days.forEach { item ->
                    if (item.day.isNotBlank() && item.count > 0) {
                        val resolvedStartIndex = item.startIndex ?: startIndexMap[item.day]
                        cloudDayCountCache[item.day] = CloudDayBucket(
                            count = item.count,
                            startIndex = resolvedStartIndex
                        )
                    }
                }
                uiState = uiState.copy(
                    timelineMinDay = result.data.minDay,
                    timelineMaxDay = result.data.maxDay,
                    timelineDays = result.data.days.map {
                        PhotoTimelineDayItem(
                            day = it.day,
                            count = it.count,
                            startIndex = it.startIndex ?: startIndexMap[it.day]
                        )
                    },
                    timelineTotalPhotos = result.data.totalPhotos,
                    cloudIndexTotalPhotos = result.data.totalPhotos
                )
            }

            is Result.Error -> {
                if (result.exception is ApiException.Unauthorized) {
                    clearAuthState("登录状态已失效，请重新登录")
                    return
                }
                // 新接口失败时回退旧接口，兼容未升级后端。
                when (val fallback = repository.adminPhotosTimeline(token, mode = "day")) {
                    is Result.Success -> {
                        // 旧接口可能没有 start_index：按“最新->最旧”顺序补算一份，保证按需加载可定位。
                        val startIndexMap = buildDayStartIndexMap(fallback.data.days)
                        fallback.data.days.forEach { item ->
                            if (item.day.isNotBlank() && item.count > 0) {
                                cloudDayCountCache[item.day] = CloudDayBucket(
                                    count = item.count,
                                    startIndex = item.startIndex ?: startIndexMap[item.day]
                                )
                            }
                        }
                        uiState = uiState.copy(
                            timelineMinDay = fallback.data.minDay,
                            timelineMaxDay = fallback.data.maxDay,
                            timelineDays = fallback.data.days.map { dayItem ->
                                dayItem.copy(startIndex = dayItem.startIndex ?: startIndexMap[dayItem.day])
                            },
                            timelineTotalPhotos = fallback.data.totalPhotos,
                            cloudIndexTotalPhotos = fallback.data.totalPhotos
                        )
                    }

                    is Result.Error -> {
                        if (fallback.exception is ApiException.Unauthorized) {
                            clearAuthState("登录状态已失效，请重新登录")
                            return
                        }
                        // 时间轴加载失败不阻断列表加载，保留旧数据继续浏览。
                        uiState = uiState.copy(
                            message = "时间轴加载失败: ${fallback.exception.message}",
                            timelineTotalPhotos = 0
                        )
                    }
                }
            }
        }
    }

    /**
     * 生成“日期 -> 云端全局起始序号”映射。
     * 若后端已提供 start_index 则优先使用；否则按日期降序累计补算（0=最新）。
     */
    private fun buildDayStartIndexMap(days: List<PhotoTimelineDayItem>): Map<String, Long> {
        val sortedDesc = days
            .filter { it.day.isNotBlank() && it.count > 0 }
            .sortedByDescending { it.day }
        var start = 0L
        val out = linkedMapOf<String, Long>()
        sortedDesc.forEach { dayItem ->
            out[dayItem.day] = dayItem.startIndex ?: start
            start += dayItem.count.coerceAtLeast(0)
        }
        return out
    }

    private fun rebuildUnifiedTimelineDays() {
        val localDayCounts = linkedMapOf<String, Int>()
        localPhotoCache.forEach { local ->
            val day = dayKeyFromTimestamp(local.modifiedTs)
            if (day.isNotBlank()) {
                localDayCounts[day] = (localDayCounts[day] ?: 0) + 1
            }
        }

        val allDays = linkedSetOf<String>()
        allDays.addAll(localDayCounts.keys)
        allDays.addAll(cloudDayCountCache.keys)
        if (allDays.isEmpty()) {
            uiState = uiState.copy(
                unifiedTimelineDays = emptyList(),
                unifiedTimelineTotalPhotos = 0
            )
            return
        }

        val parsedDays = allDays.mapNotNull { day ->
            runCatching { LocalDate.parse(day, DateTimeFormatter.ISO_LOCAL_DATE) }.getOrNull()
        }
        if (parsedDays.isEmpty()) {
            uiState = uiState.copy(
                unifiedTimelineDays = emptyList(),
                unifiedTimelineTotalPhotos = 0
            )
            return
        }

        // 仅保留“有照片”的日期槽位，滑块只在这些日期上定位。
        val out = parsedDays
            .distinct()
            .sortedDescending()
            .map { localDate ->
                val day = localDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
                val localCount = localDayCounts[day] ?: 0
                val cloudBucket = cloudDayCountCache[day]
                val cloudCount = cloudBucket?.count ?: 0
                UnifiedTimelineDaySlot(
                    day = day,
                    localCount = localCount,
                    cloudCount = cloudCount,
                    totalCount = localCount + cloudCount,
                    cloudStartIndex = cloudBucket?.startIndex
                )
            }
            .filter { it.totalCount > 0 }

        uiState = uiState.copy(
            unifiedTimelineDays = out,
            unifiedTimelineTotalPhotos = out.sumOf { it.totalCount.coerceAtLeast(0) }
        )
    }

    private fun dayKeyFromTimestamp(timestampSec: Long): String {
        val safeEpochSec = timestampSec.coerceAtLeast(0L)
        return Instant.ofEpochSecond(safeEpochSec)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
            .format(DateTimeFormatter.ISO_LOCAL_DATE)
    }

    private suspend fun fetchPage(
        page: Int,
        initialLoad: Boolean,
        anchorDay: String? = null,
        anchorIndex: Long? = null,
        anchorMode: String? = null,
        resetCache: Boolean = false,
        direction: PageLoadDirection = PageLoadDirection.OLDER,
        anchorPageHint: Int? = null
    ) {
        val requestVersion = beginGalleryRequest()
        val token = uiState.authToken
        if (token.isNullOrBlank()) {
            clearAuthState("登录状态已失效，请重新登录")
            return
        }
        var result = repository.adminListPhotos(
            token = token,
            page = page,
            pageSize = uiState.pageSize,
            anchorDay = anchorDay,
            anchorIndex = anchorIndex,
            anchorMode = anchorMode
        )

        var usedLegacyPageFallback = false
        val pageSize = uiState.pageSize.coerceAtLeast(1)
        val targetIndexInPage = anchorIndex?.let { (it % pageSize).toInt().coerceAtLeast(0) }
        // 兼容旧后端：若不支持 anchor_index(index 模式) 导致 400，则回退为“按页跳转”。
        // 这样可以继续精确到目标图片，而不是退化到“某天第一张”。
        if (
            anchorIndex != null &&
            anchorMode == "index" &&
            result is Result.Error &&
            result.exception is ApiException.BadRequest
        ) {
            val fallbackPage = (anchorIndex / pageSize).toInt() + 1
            result = repository.adminListPhotos(
                token = token,
                page = fallbackPage,
                pageSize = pageSize,
                anchorDay = null,
                anchorIndex = null,
                anchorMode = null
            )
            usedLegacyPageFallback = result is Result.Success
        }
        when (result) {
            is Result.Success -> {
                if (!isLatestGalleryRequest(requestVersion)) {
                    return
                }
                val items = result.data.items
                if (resetCache) {
                    cloudPhotoCache.clear()
                }
                appendCloudPhotos(items)
                val unified = buildUnifiedGalleryPhotos()
                val pendingSeekCloudId = if (direction == PageLoadDirection.SEEK) {
                    if (anchorIndex != null) {
                        if (usedLegacyPageFallback) {
                            items.getOrNull((targetIndexInPage ?: 0).coerceAtMost(items.lastIndex))?.id
                        } else {
                            // 新后端 index 锚点：返回列表首张就是目标图。
                            items.firstOrNull()?.id
                        }
                    } else {
                        // 日期锚点：定位到返回窗口首图，确保 seek 完成后再释放锁定态。
                        items.firstOrNull()?.id
                    }
                } else null
                val hasMoreOlder = items.size >= uiState.pageSize
                val effectiveAnchorPage = anchorPageHint?.coerceAtLeast(1) ?: 1
                val nextPageValue = when (direction) {
                    PageLoadDirection.SEEK -> {
                        if (hasMoreOlder) effectiveAnchorPage + 1 else effectiveAnchorPage
                    }
                    PageLoadDirection.OLDER -> {
                        if (hasMoreOlder) page + 1 else page
                    }
                    PageLoadDirection.RESET -> {
                        if (hasMoreOlder) page + 1 else page
                    }
                    PageLoadDirection.NEWER -> uiState.nextPage
                }
                val prevPageValue = when (direction) {
                    PageLoadDirection.SEEK -> (effectiveAnchorPage - 1).coerceAtLeast(0)
                    PageLoadDirection.NEWER -> (page - 1).coerceAtLeast(0)
                    PageLoadDirection.RESET -> 0
                    PageLoadDirection.OLDER -> uiState.prevPage
                }
                val hasMoreNewer = when (direction) {
                    PageLoadDirection.SEEK -> effectiveAnchorPage > 1
                    PageLoadDirection.NEWER -> page > 1
                    PageLoadDirection.RESET -> false
                    PageLoadDirection.OLDER -> uiState.hasMoreNewer
                }
                val hasMoreOlderState = when (direction) {
                    PageLoadDirection.NEWER -> uiState.hasMore
                    else -> hasMoreOlder
                }
                val keepSeeking = direction == PageLoadDirection.SEEK && pendingSeekCloudId != null
                uiState = uiState.copy(
                    loading = false,
                    pullRefreshing = false,
                    loadingMore = false,
                    galleryPhotos = unified,
                    nextPage = nextPageValue,
                    prevPage = prevPageValue,
                    hasMore = hasMoreOlderState,
                    hasMoreNewer = hasMoreNewer,
                    pendingSeekCloudPhotoId = pendingSeekCloudId,
                    timelineSeeking = keepSeeking,
                    timelineSeekTargetDay = if (keepSeeking) uiState.timelineSeekTargetDay else null,
                    message = ""
                )
            }
            is Result.Error -> {
                if (!isLatestGalleryRequest(requestVersion)) {
                    return
                }
                if (result.exception is ApiException.Unauthorized) {
                    clearAuthState("登录状态已失效，请重新登录")
                    return
                }
                uiState = uiState.copy(
                    loading = false,
                    pullRefreshing = false,
                    loadingMore = false,
                    galleryPhotos = buildUnifiedGalleryPhotos(),
                    pendingSeekCloudPhotoId = null,
                    timelineSeeking = false,
                    timelineSeekTargetDay = null,
                    message = when {
                        anchorIndex != null -> "图片定位失败: ${result.exception.message}"
                        !anchorDay.isNullOrBlank() -> "日期跳转失败: ${result.exception.message}"
                        initialLoad -> "加载失败: ${result.exception.message}"
                        else -> "分页加载失败: ${result.exception.message}"
                    }
                )
            }
        }
    }

    private fun beginGalleryRequest(): Long {
        galleryRequestVersion += 1
        return galleryRequestVersion
    }

    private fun isLatestGalleryRequest(version: Long): Boolean {
        return version == galleryRequestVersion
    }

    // ==================== 相册（按文件夹）浏览 ====================

    /**
     * 加载可浏览的相册根目录（对应后端已启用扫描目录）
     */
    fun loadAlbumRoots(forceRefresh: Boolean = false) {
        val token = requireAuthToken() ?: return
        if (uiState.albumLoading && !forceRefresh) return
        if (!forceRefresh && uiState.albumRoots.isNotEmpty()) return

        viewModelScope.launch {
            uiState = uiState.copy(albumLoading = true)
            val previousSelectedRootId = uiState.selectedAlbumRootId
            when (val result = repository.albumRoots(token)) {
                is Result.Success -> {
                    val roots = result.data
                    val selectedRootId =
                        previousSelectedRootId?.takeIf { rootId -> roots.any { it.id == rootId } }
                            ?: roots.firstOrNull()?.id

                    uiState = uiState.copy(
                        albumLoading = false,
                        albumRoots = roots,
                        selectedAlbumRootId = selectedRootId,
                        albumCurrentFolder = if (selectedRootId == null) "" else uiState.albumCurrentFolder
                    )

                    if (selectedRootId == null) {
                        uiState = uiState.copy(
                            albumChildren = emptyList(),
                            albumBreadcrumbs = emptyList(),
                            albumParentFolder = null,
                            albumPhotos = emptyList(),
                            albumNextPage = 1,
                            albumHasMore = true
                        )
                    } else if (forceRefresh || selectedRootId != previousSelectedRootId) {
                        fetchAlbumFolder(selectedRootId, "", page = 1, reset = true)
                    }
                }

                is Result.Error -> {
                    if (result.exception is ApiException.Unauthorized) {
                        clearAuthState("登录状态已失效，请重新登录")
                        return@launch
                    }
                    uiState = uiState.copy(
                        albumLoading = false,
                        message = "加载相册目录失败: ${result.exception.message}"
                    )
                }
            }
        }
    }

    /**
     * 打开相册根目录
     */
    fun openAlbumRoot(rootId: Long) {
        val token = requireAuthToken() ?: return
        viewModelScope.launch {
            fetchAlbumFolder(rootId, folder = "", page = 1, reset = true, token = token)
        }
    }

    /**
     * 打开子目录
     */
    fun openAlbumFolder(folder: String) {
        val token = requireAuthToken() ?: return
        val rootId = uiState.selectedAlbumRootId ?: return
        viewModelScope.launch {
            fetchAlbumFolder(rootId, folder = folder, page = 1, reset = true, token = token)
        }
    }

    /**
     * 返回上级目录
     */
    fun openAlbumParentFolder() {
        val parent = uiState.albumParentFolder ?: return
        openAlbumFolder(parent)
    }

    /**
     * 刷新当前目录
     */
    fun refreshAlbumFolder() {
        val token = requireAuthToken() ?: return
        val rootId = uiState.selectedAlbumRootId ?: return
        viewModelScope.launch {
            fetchAlbumFolder(
                rootId = rootId,
                folder = uiState.albumCurrentFolder,
                page = 1,
                reset = true,
                token = token
            )
        }
    }

    /**
     * 加载当前目录下一页照片
     */
    fun loadMoreAlbumPhotos() {
        if (uiState.albumLoading || uiState.albumLoadingMore || !uiState.albumHasMore) return
        val token = requireAuthToken() ?: return
        val rootId = uiState.selectedAlbumRootId ?: return
        val nextPage = uiState.albumNextPage

        viewModelScope.launch {
            fetchAlbumFolder(
                rootId = rootId,
                folder = uiState.albumCurrentFolder,
                page = nextPage,
                reset = false,
                token = token
            )
        }
    }

    // ==================== 扫描功能 ====================

    fun scanDefaultDir() {
        if (uiState.loading) return

        viewModelScope.launch {
            uiState = uiState.copy(loading = true, message = "正在扫描目录...")
            when (val result = repository.scanPhotos()) {
                is Result.Success -> {
                    val response = result.data
                    uiState = uiState.copy(
                        loading = false,
                        message = "扫描完成: 文件 ${response.scannedFiles}，媒体 ${response.mediaFiles}"
                    )
                    refresh()
                }
                is Result.Error -> {
                    uiState = uiState.copy(
                        loading = false,
                        message = "扫描失败: ${result.exception.message}"
                    )
                }
            }
        }
    }

    // ==================== 管理员功能 ====================

    /**
     * 管理员登录
     */
    fun adminLogin(username: String, password: String, onSuccess: () -> Unit = {}, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            uiState = uiState.copy(loading = true, message = "正在登录...")
            when (val result = repository.adminLogin(username, password)) {
                is Result.Success -> {
                    val token = result.data.token
                    // 获取用户信息
                    when (val meResult = repository.adminMe(token)) {
                        is Result.Success -> {
                            authDataStore.saveAuth(token, meResult.data)
                            uiState = uiState.copy(
                                loading = false,
                                isLoggedIn = true,
                                authToken = token,
                                currentUser = meResult.data,
                                message = "登录成功，欢迎 ${meResult.data.username}"
                            )
                            refresh()
                            loadBackupServerStatus()
                            refreshBackupBuckets()
                            loadAlbumRoots(forceRefresh = true)
                            ensurePeriodicBackupRegistration()
                            onSuccess()
                        }
                        is Result.Error -> {
                            uiState = uiState.copy(
                                loading = false,
                                message = "获取用户信息失败: ${meResult.exception.message}"
                            )
                            onError(meResult.exception.message ?: "获取用户信息失败")
                        }
                    }
                }
                is Result.Error -> {
                    uiState = uiState.copy(
                        loading = false,
                        message = "登录失败: ${result.exception.message}"
                    )
                    onError(result.exception.message ?: "登录失败")
                }
            }
        }
    }

    /**
     * 加载扫描任务
     */
    fun loadScanJobs() {
        val token = requireAuthToken() ?: return
        viewModelScope.launch {
            when (val result = repository.listScanJobs(token)) {
                is Result.Success -> {
                    uiState = uiState.copy(scanJobs = result.data)
                }
                is Result.Error -> {
                    handleAdminError("加载任务失败", result.exception)
                }
            }
        }
    }

    /**
     * 启动扫描状态轮询（目录 + 扫描任务）
     */
    fun startScanProgressMonitor() {
        if (scanProgressJob?.isActive == true) return
        scanProgressJob = viewModelScope.launch {
            while (isActive) {
                if (uiState.isLoggedIn) {
                    refreshScanOverviewSilently()
                } else {
                    uiState = uiState.copy(
                        scanJobs = emptyList(),
                        roots = emptyList()
                    )
                }
                delay(SCAN_MONITOR_INTERVAL_MS)
            }
        }
    }

    /**
     * 停止扫描状态轮询
     */
    fun stopScanProgressMonitor() {
        scanProgressJob?.cancel()
        scanProgressJob = null
    }

    /**
     * 开始扫描任务
     */
    fun startScan(rootPath: String? = null) {
        if (uiState.scanStarting) {
            uiState = uiState.copy(message = "扫描任务启动中，请稍候")
            return
        }
        val requestedRoot = rootPath?.trim()?.takeIf { it.isNotEmpty() }
        val hasConflict = uiState.scanJobs.any { existing ->
            existing.isActive() && isScanRootConflict(existing.rootPath, requestedRoot)
        }
        if (hasConflict) {
            uiState = uiState.copy(message = "该目录已有扫描任务在执行，请勿重复启动")
            return
        }

        val token = requireAuthToken() ?: return
        viewModelScope.launch {
            uiState = uiState.copy(
                scanStarting = true,
                message = "正在启动扫描任务..."
            )
            when (val result = repository.adminScan(token, rootPath)) {
                is Result.Success -> {
                    uiState = uiState.copy(
                        scanStarting = false,
                        scanJobs = listOf(result.data) + uiState.scanJobs
                    )
                }
                is Result.Error -> {
                    uiState = uiState.copy(scanStarting = false)
                    handleAdminError("启动扫描失败", result.exception)
                }
            }
        }
    }

    /**
     * 停止扫描任务
     */
    fun stopScanJob(jobId: String) {
        val token = requireAuthToken() ?: return
        viewModelScope.launch {
            when (val result = repository.stopScanJob(token, jobId)) {
                is Result.Success -> {
                    uiState = uiState.copy(
                        message = "已请求停止任务",
                        scanJobs = uiState.scanJobs.map {
                            if (it.jobId == jobId) result.data else it
                        }
                    )
                }
                is Result.Error -> {
                    handleAdminError("停止任务失败", result.exception)
                }
            }
        }
    }

    /**
     * 加载扫描目录
     */
    fun loadRoots() {
        val token = requireAuthToken() ?: return
        viewModelScope.launch {
            when (val result = repository.listRoots(token)) {
                is Result.Success -> {
                    uiState = uiState.copy(roots = result.data)
                }
                is Result.Error -> {
                    handleAdminError("加载目录失败", result.exception)
                }
            }
        }
    }

    /**
     * 添加扫描目录
     */
    fun addRoot(rootPath: String, onSuccess: () -> Unit = {}) {
        val token = requireAuthToken() ?: return
        viewModelScope.launch {
            when (val result = repository.addRoot(token, rootPath)) {
                is Result.Success -> {
                    uiState = uiState.copy(
                        roots = uiState.roots + result.data,
                        message = "目录添加成功"
                    )
                    onSuccess()
                }
                is Result.Error -> {
                    handleAdminError("添加目录失败", result.exception)
                }
            }
        }
    }

    /**
     * 删除扫描目录
     */
    fun deleteRoot(rootId: Long) {
        val token = requireAuthToken() ?: return
        viewModelScope.launch {
            when (val result = repository.deleteRoot(token, rootId)) {
                is Result.Success -> {
                    uiState = uiState.copy(
                        roots = uiState.roots.filter { it.id != rootId },
                        message = "目录已删除"
                    )
                }
                is Result.Error -> {
                    handleAdminError("删除目录失败", result.exception)
                }
            }
        }
    }

    /**
     * 加载扫描设置
     */
    fun loadScanSettings() {
        val token = requireAuthToken() ?: return
        viewModelScope.launch {
            when (val result = repository.getScanSettings(token)) {
                is Result.Success -> {
                    uiState = uiState.copy(scanSettings = result.data)
                }
                is Result.Error -> {
                    handleAdminError("加载设置失败", result.exception)
                }
            }
        }
    }

    /**
     * 更新扫描设置
     */
    fun updateScanSettings(enabled: Boolean? = null, intervalSecs: Long? = null) {
        val token = requireAuthToken() ?: return
        viewModelScope.launch {
            when (val result = repository.updateScanSettings(token, enabled, intervalSecs)) {
                is Result.Success -> {
                    uiState = uiState.copy(
                        scanSettings = result.data,
                        message = "设置已更新"
                    )
                }
                is Result.Error -> {
                    handleAdminError("更新设置失败", result.exception)
                }
            }
        }
    }

    // ==================== 手机备份 ====================

    /**
     * 刷新本地相册 bucket 列表
     */
    fun refreshBackupBuckets() {
        val app = getApplication<Application>()
        if (!hasPhotoReadPermission(app)) {
            uiState = uiState.copy(
                backupBuckets = emptyList(),
                message = "未授予媒体读取权限，无法读取手机相册目录"
            )
            return
        }

        viewModelScope.launch {
            val buckets = queryLocalBuckets()
            // 清理已经不存在的 bucket 选择项，避免无效配置残留。
            val validBucketIds = buckets.map { it.bucketId }.toSet()
            val cleanedSelected = uiState.selectedBackupBucketIds.filterTo(mutableSetOf()) { id ->
                validBucketIds.contains(id)
            }
            if (cleanedSelected != uiState.selectedBackupBucketIds) {
                backupDataStore.saveSelectedBucketIds(cleanedSelected)
            }

            uiState = uiState.copy(
                backupBuckets = buckets,
                selectedBackupBucketIds = cleanedSelected
            )
        }
    }

    /**
     * 切换备份目录选择
     */
    fun toggleBackupBucket(bucketId: String, checked: Boolean) {
        val nextSelected = uiState.selectedBackupBucketIds.toMutableSet().apply {
            if (checked) add(bucketId) else remove(bucketId)
        }
        uiState = uiState.copy(selectedBackupBucketIds = nextSelected)
        viewModelScope.launch {
            backupDataStore.saveSelectedBucketIds(nextSelected)
        }
    }

    /**
     * 开启/关闭自动备份
     */
    fun setAutoBackupEnabled(enabled: Boolean) {
        uiState = uiState.copy(autoBackupEnabled = enabled)
        viewModelScope.launch {
            backupDataStore.saveAutoBackupEnabled(enabled)
            ensurePeriodicBackupRegistration()
        }
    }

    /**
     * 立即触发一次后台备份
     */
    fun triggerBackupNow() {
        val app = getApplication<Application>()
        if (!uiState.isLoggedIn) {
            uiState = uiState.copy(message = "请先登录后再执行备份")
            return
        }
        if (!hasPhotoReadPermission(app)) {
            uiState = uiState.copy(message = "请先授予媒体读取权限")
            return
        }
        if (uiState.selectedBackupBucketIds.isEmpty()) {
            uiState = uiState.copy(message = "请先选择需要备份的相册目录")
            return
        }

        BackupScheduler.enqueueManualBackup(app)
        uiState = uiState.copy(
            backupRunning = true,
            backupCurrentFile = "",
            backupUploadedCount = 0,
            backupTotalCount = 0,
            backupFailedCount = 0,
            backupUploadedBytes = 0L,
            backupSpeedBytesPerSec = 0L
        )
        viewModelScope.launch {
            refreshBackupRunningState()
        }
    }

    fun stopBackupNow() {
        val app = getApplication<Application>()
        if (!uiState.isLoggedIn) {
            uiState = uiState.copy(message = "请先登录后再操作备份")
            return
        }
        BackupScheduler.stopBackupNow(
            context = app,
            keepPeriodicSchedule = uiState.autoBackupEnabled
        )
        uiState = uiState.copy(
            message = "已请求停止备份任务",
            backupRunning = false
        )
        viewModelScope.launch {
            // 给 WorkManager 一点时间同步状态。
            delay(300L)
            refreshBackupRunningState()
        }
    }

    /**
     * 刷新备份状态（服务端 + 本地）
     */
    fun refreshBackupStatus() {
        loadBackupServerStatus()
        viewModelScope.launch {
            restoreBackupLocalState()
            refreshBackupRunningState()
        }
    }

    /**
     * 退出登录
     */
    fun logout() {
        viewModelScope.launch {
            authDataStore.clearAuth()
            BackupScheduler.setPeriodicBackupEnabled(getApplication(), false)
        }
        stopScanProgressMonitor()
        galleryRebuildJob?.cancel()
        pendingCloudTotalHint = 0
        cloudPhotoCache.clear()
        cloudIndexCache.clear()
        cloudDayCountCache.clear()
        cloudGlobalIndexById.clear()
        loadedCloudRanges.clear()
        inflightCloudRanges.clear()
        localPhotoCache.clear()
        uiState = uiState.copy(
            isLoggedIn = false,
            authToken = null,
            currentUser = null,
            pullRefreshing = false,
            galleryPhotos = emptyList(),
            galleryIndexItems = emptyList(),
            cloudIndexTotalPhotos = 0,
            nextPage = 1,
            prevPage = 0,
            hasMore = true,
            hasMoreNewer = false,
            timelineMinDay = null,
            timelineMaxDay = null,
            timelineDays = emptyList(),
            timelineTotalPhotos = 0,
            unifiedTimelineDays = emptyList(),
            unifiedTimelineTotalPhotos = 0,
            timelineSeeking = false,
            timelineSeekTargetDay = null,
            pendingSeekCloudPhotoId = null,
            albumLoading = false,
            albumLoadingMore = false,
            albumRoots = emptyList(),
            selectedAlbumRootId = null,
            albumCurrentFolder = "",
            albumParentFolder = null,
            albumBreadcrumbs = emptyList(),
            albumChildren = emptyList(),
            albumPhotos = emptyList(),
            albumNextPage = 1,
            albumHasMore = true,
            scanJobs = emptyList(),
            scanStarting = false,
            roots = emptyList(),
            scanSettings = null,
            backupStatus = null,
            backupRunning = false,
            backupCurrentFile = "",
            backupUploadedCount = 0,
            backupTotalCount = 0,
            backupFailedCount = 0,
            backupUploadedBytes = 0L,
            backupSpeedBytesPerSec = 0L,
            message = "已退出登录"
        )
        refresh()
    }

    // ==================== 私有方法 ====================

    private suspend fun restoreBackupLocalState() {
        val selected = backupDataStore.selectedBucketIds.first()
        val autoEnabled = backupDataStore.autoBackupEnabled.first()
        val lastRunAt = backupDataStore.lastBackupAt.first()
        val lastMessage = backupDataStore.lastBackupMessage.first().orEmpty()
        uiState = uiState.copy(
            selectedBackupBucketIds = selected,
            autoBackupEnabled = autoEnabled,
            backupLastRunAt = lastRunAt,
            backupLastMessage = lastMessage
        )
    }

    private fun loadBackupServerStatus() {
        val token = uiState.authToken ?: return
        viewModelScope.launch {
            when (val result = repository.backupStatus(token)) {
                is Result.Success -> {
                    uiState = uiState.copy(backupStatus = result.data)
                }

                is Result.Error -> {
                    if (result.exception is ApiException.Unauthorized) {
                        clearAuthState("登录状态已失效，请重新登录")
                        return@launch
                    }
                    uiState = uiState.copy(
                        message = "读取备份状态失败: ${result.exception.message}"
                    )
                }
            }
        }
    }

    private suspend fun refreshBackupRunningState() {
        val app = getApplication<Application>()
        val snapshot = BackupScheduler.getBackupProgressSnapshot(app)
        uiState = uiState.copy(
            backupRunning = snapshot.running,
            backupCurrentFile = snapshot.currentFile.orEmpty(),
            backupUploadedCount = snapshot.uploadedCount,
            backupTotalCount = snapshot.totalCount,
            backupFailedCount = snapshot.failedCount,
            backupUploadedBytes = snapshot.uploadedBytes,
            backupSpeedBytesPerSec = snapshot.speedBytesPerSec
        )
    }

    private fun startBackupProgressMonitor() {
        backupProgressJob?.cancel()
        backupProgressJob = viewModelScope.launch {
            while (true) {
                if (uiState.isLoggedIn) {
                    refreshBackupRunningState()
                } else {
                    uiState = uiState.copy(
                        backupRunning = false,
                        backupCurrentFile = "",
                        backupUploadedCount = 0,
                        backupTotalCount = 0,
                        backupFailedCount = 0,
                        backupUploadedBytes = 0L,
                        backupSpeedBytesPerSec = 0L
                    )
                }
                delay(900L)
            }
        }
    }

    private suspend fun ensurePeriodicBackupRegistration() {
        val app = getApplication<Application>()
        // 备份链路支持图片+视频，因此只要任一媒体读取权限可用即可启用。
        val shouldEnable = uiState.isLoggedIn && uiState.autoBackupEnabled && hasPhotoReadPermission(app)
        BackupScheduler.setPeriodicBackupEnabled(app, shouldEnable)
        refreshBackupRunningState()
    }

    private suspend fun queryLocalBuckets(): List<BackupBucketItem> = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        val resolver = app.contentResolver
        val canReadImages = hasImageReadPermission(app)
        val canReadVideos = hasVideoReadPermission(app)
        if (!canReadImages && !canReadVideos) {
            return@withContext emptyList()
        }

        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"

        data class BucketAcc(
            val bucketId: String, // bucket id
            val bucketName: String, // bucket 名称
            var photoCount: Int, // 媒体计数（图片+视频）
            var latestTs: Long // 最近修改时间
        )

        val map = LinkedHashMap<String, BucketAcc>()

        if (canReadImages) {
            val imageUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val imageProjection = arrayOf(
                MediaStore.Images.Media.BUCKET_ID,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Images.Media.DATE_MODIFIED
            )
            resolver.query(imageUri, imageProjection, null, null, sortOrder)?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
                val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val modifiedIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)

                while (cursor.moveToNext()) {
                    val bucketId = cursor.getString(idIndex) ?: continue
                    val bucketName = cursor.getString(nameIndex)?.ifBlank { "未命名相册" } ?: "未命名相册"
                    val modifiedTs = cursor.getLong(modifiedIndex)

                    val acc = map.getOrPut(bucketId) {
                        BucketAcc(
                            bucketId = bucketId,
                            bucketName = bucketName,
                            photoCount = 0,
                            latestTs = modifiedTs
                        )
                    }
                    acc.photoCount += 1
                    if (modifiedTs > acc.latestTs) {
                        acc.latestTs = modifiedTs
                    }
                }
            }
        }

        if (canReadVideos) {
            val videoUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val videoProjection = arrayOf(
                MediaStore.Video.Media.BUCKET_ID,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Video.Media.DATE_MODIFIED
            )
            resolver.query(videoUri, videoProjection, null, null, sortOrder)?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_ID)
                val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                val modifiedIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)

                while (cursor.moveToNext()) {
                    val bucketId = cursor.getString(idIndex) ?: continue
                    val bucketName = cursor.getString(nameIndex)?.ifBlank { "未命名相册" } ?: "未命名相册"
                    val modifiedTs = cursor.getLong(modifiedIndex)

                    val acc = map.getOrPut(bucketId) {
                        BucketAcc(
                            bucketId = bucketId,
                            bucketName = bucketName,
                            photoCount = 0,
                            latestTs = modifiedTs
                        )
                    }
                    acc.photoCount += 1
                    if (modifiedTs > acc.latestTs) {
                        acc.latestTs = modifiedTs
                    }
                }
            }
        }

        map.values
            .sortedByDescending { it.latestTs }
            .map { acc ->
                BackupBucketItem(
                    bucketId = acc.bucketId,
                    bucketName = acc.bucketName,
                    photoCount = acc.photoCount,
                    latestModifiedTs = acc.latestTs
                )
            }
    }

    fun hasPhotoReadPermission(): Boolean {
        return hasPhotoReadPermission(getApplication())
    }

    private fun hasPhotoReadPermission(application: Application): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+ 图片/视频权限分离：任一权限可读取对应媒体。
            hasImageReadPermission(application) || hasVideoReadPermission(application)
        } else {
            ContextCompat.checkSelfPermission(
                application,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasImageReadPermission(application: Application): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                application,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                application,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasVideoReadPermission(application: Application): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                application,
                Manifest.permission.READ_MEDIA_VIDEO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                application,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun appendCloudPhotos(newList: List<PhotoItem>) {
        if (newList.isEmpty()) return
        val existedIds = cloudPhotoCache.map { it.id }.toHashSet()
        newList.forEach { item ->
            if (!existedIds.contains(item.id)) {
                cloudPhotoCache.add(item)
                existedIds.add(item.id)
            }
        }
    }

    /**
     * 合并窗口接口返回的云端照片，并记录全局序号映射。
     */
    private fun appendCloudWindow(response: PhotoWindowResponse) {
        if (response.items.isEmpty()) return
        val photoItems = response.items.map { item ->
            cloudGlobalIndexById[item.id] = item.globalIndex
            PhotoItem(
                id = item.id,
                fileName = item.fileName,
                fileSize = item.fileSize,
                modifiedTs = item.modifiedTs,
                path = item.path,
                mediaType = item.mediaType,
                durationMs = item.durationMs,
                width = item.width,
                height = item.height
            )
        }
        appendCloudPhotos(photoItems)
    }

    /**
     * 向区间集合中新增一个区间，并做相邻/重叠合并。
     */
    private fun addRange(ranges: MutableList<LongRange>, newRange: LongRange) {
        if (newRange.first > newRange.last) return
        ranges.add(newRange)
        val merged = mergeRanges(ranges)
        ranges.clear()
        ranges.addAll(merged)
    }

    /**
     * 判断目标区间是否已被 loadedCloudRanges 完整覆盖。
     */
    private fun isRangeFullyLoaded(target: LongRange): Boolean {
        if (target.isEmpty()) return true
        val mergedLoaded = mergeRanges(loadedCloudRanges)
        if (mergedLoaded.isEmpty()) return false
        var cursor = target.first
        mergedLoaded.forEach { loaded ->
            if (loaded.last < cursor) return@forEach
            if (loaded.first > cursor) return false
            cursor = loaded.last + 1L
            if (cursor > target.last) return true
        }
        return cursor > target.last
    }

    /**
     * 判断目标区间是否与正在请求中的区间有交集。
     */
    private fun hasInflightOverlap(target: LongRange): Boolean {
        if (target.isEmpty()) return false
        return inflightCloudRanges.any { inflight ->
            inflight.first <= target.last && inflight.last >= target.first
        }
    }

    /**
     * 计算目标区间中尚未覆盖的子区间集合。
     */
    private fun subtractCoveredRanges(target: LongRange, covered: List<LongRange>): List<LongRange> {
        if (target.first > target.last) return emptyList()
        val sortedCovered = covered
            .filter { it.first <= it.last }
            .sortedBy { it.first }
        if (sortedCovered.isEmpty()) return listOf(target)

        val out = mutableListOf<LongRange>()
        var cursor = target.first
        sortedCovered.forEach { range ->
            if (range.last < cursor) return@forEach
            if (range.first > target.last) return@forEach
            if (range.first > cursor) {
                out.add(cursor..minOf(target.last, range.first - 1L))
            }
            if (range.last + 1L > cursor) {
                cursor = range.last + 1L
            }
        }
        if (cursor <= target.last) {
            out.add(cursor..target.last)
        }
        return out.filter { it.first <= it.last }
    }

    /**
     * 合并重叠/相邻区间，减少请求碎片。
     */
    private fun mergeRanges(ranges: List<LongRange>): List<LongRange> {
        if (ranges.isEmpty()) return emptyList()
        return ranges
            .filter { it.first <= it.last }
            .sortedBy { it.first }
            .fold(mutableListOf<LongRange>()) { acc, range ->
                if (acc.isEmpty()) {
                    acc.add(range)
                    return@fold acc
                }
                val last = acc.last()
                if (range.first <= last.last + 1L) {
                    acc[acc.lastIndex] = last.first..maxOf(last.last, range.last)
                } else {
                    acc.add(range)
                }
                acc
            }
    }

    /**
     * 将大区间按固定大小切分，避免单次请求/单次回包过大。
     */
    private fun splitRanges(ranges: List<LongRange>, maxSize: Int): List<LongRange> {
        val safeMax = maxSize.coerceAtLeast(1).toLong()
        val out = mutableListOf<LongRange>()
        ranges.forEach { range ->
            var start = range.first
            while (start <= range.last) {
                val end = minOf(range.last, start + safeMax - 1L)
                out.add(start..end)
                start = end + 1L
            }
        }
        return out
    }

    private suspend fun fetchAlbumFolder(
        rootId: Long,
        folder: String,
        page: Int,
        reset: Boolean,
        token: String? = null
    ) {
        val authToken = token ?: requireAuthToken() ?: return
        if (reset) {
            uiState = uiState.copy(
                albumLoading = true,
                albumLoadingMore = false
            )
        } else {
            uiState = uiState.copy(albumLoadingMore = true)
        }

        when (
            val result = repository.albumFolder(
                token = authToken,
                rootId = rootId,
                folder = folder.ifBlank { null },
                page = page,
                pageSize = uiState.pageSize
            )
        ) {
            is Result.Success -> {
                val response = result.data
                val pagePhotos = response.photos.map { item -> mapAlbumPhotoToUnified(item) }
                val mergedPhotos = if (reset) {
                    pagePhotos
                } else {
                    appendUniqueAlbumPhotos(uiState.albumPhotos, pagePhotos)
                }

                uiState = uiState.copy(
                    albumLoading = false,
                    albumLoadingMore = false,
                    albumRoots = uiState.albumRoots.ifEmpty {
                        listOf(AlbumRootItem(id = response.rootId, rootPath = response.rootPath))
                    },
                    selectedAlbumRootId = response.rootId,
                    albumCurrentFolder = response.folder,
                    albumParentFolder = response.parentFolder,
                    albumBreadcrumbs = response.breadcrumbs,
                    albumChildren = response.children,
                    albumPhotos = mergedPhotos,
                    albumHasMore = response.hasMore,
                    albumNextPage = if (response.hasMore) page + 1 else page
                )
            }

            is Result.Error -> {
                if (result.exception is ApiException.Unauthorized) {
                    clearAuthState("登录状态已失效，请重新登录")
                    return
                }
                uiState = uiState.copy(
                    albumLoading = false,
                    albumLoadingMore = false,
                    message = "加载相册目录失败: ${result.exception.message}"
                )
            }
        }
    }

    private fun mapAlbumPhotoToUnified(photo: PhotoItem): UnifiedPhotoItem {
        return mapCloudPhotoToUnified(photo, "album-cloud")
    }

    private fun mapCloudPhotoToUnified(photo: PhotoItem, uidPrefix: String): UnifiedPhotoItem {
        return UnifiedPhotoItem(
            uid = "$uidPrefix-${photo.id}",
            matchKey = buildMatchKey(photo.mediaType, photo.fileName, photo.fileSize, photo.modifiedTs),
            fileName = photo.fileName,
            fileSize = photo.fileSize,
            modifiedTs = photo.modifiedTs,
            localUri = null,
            cloudPath = photo.path,
            cloudPhotoId = photo.id,
            cloudGlobalIndex = cloudGlobalIndexById[photo.id],
            mediaType = photo.mediaType,
            durationMs = photo.durationMs,
            width = photo.width,
            height = photo.height,
            syncStatus = SyncStatus.CLOUD_ONLY
        )
    }

    private fun appendUniqueAlbumPhotos(
        oldList: List<UnifiedPhotoItem>,
        newList: List<UnifiedPhotoItem>
    ): List<UnifiedPhotoItem> {
        if (newList.isEmpty()) return oldList
        val exists = oldList.map { it.uid }.toHashSet()
        val appended = newList.filterNot { exists.contains(it.uid) }
        return oldList + appended
    }

    private suspend fun refreshLocalGalleryCache() {
        localPhotoCache.clear()
        localPhotoCache.addAll(queryLocalGalleryPhotos())
    }

    /**
     * 刷新云端全量轻量索引（分页拉取）。
     */
    private suspend fun refreshCloudIndexCache() {
        val token = uiState.authToken ?: return
        cloudIndexCache.clear()
        cloudGlobalIndexById.clear()

        val indexPageSize = 500
        val legacyPageSize = 200
        var page = 1
        var totalFromApi = 0
        var useLegacyList = false

        while (true) {
            val result = if (!useLegacyList) {
                repository.adminListPhotosIndex(token, page = page, pageSize = indexPageSize)
            } else {
                // 兼容旧后端：回退到 admin/photos 做全量分页。
                repository.adminListPhotos(token, page = page, pageSize = legacyPageSize)
                    .let { listResult ->
                        when (listResult) {
                            is Result.Success -> Result.Success(
                                PhotoIndexResponse(
                                    page = listResult.data.page,
                                    pageSize = listResult.data.pageSize,
                                    total = 0, // 旧接口无 total，最终使用已加载数量兜底
                                    items = listResult.data.items
                                )
                            )
                            is Result.Error -> Result.Error(listResult.exception)
                        }
                    }
            }

            when (result) {
                is Result.Success -> {
                    val response = result.data
                    val items = response.items
                    if (!useLegacyList && totalFromApi <= 0) {
                        totalFromApi = response.total.coerceAtLeast(0)
                    }
                    if (items.isEmpty()) break

                    val effectivePageSize = if (useLegacyList) legacyPageSize else indexPageSize
                    val startIndex = ((page - 1).toLong() * effectivePageSize.toLong()).coerceAtLeast(0L)
                    items.forEachIndexed { offset, item ->
                        cloudIndexCache.add(item)
                        cloudGlobalIndexById[item.id] = startIndex + offset.toLong()
                    }

                    val loaded = cloudIndexCache.size
                    if (useLegacyList) {
                        if (items.size < legacyPageSize) {
                            break
                        }
                    } else if (loaded >= totalFromApi || items.size < indexPageSize) {
                        break
                    }
                    page += 1
                }

                is Result.Error -> {
                    if (result.exception is ApiException.Unauthorized) {
                        clearAuthState("登录状态已失效，请重新登录")
                        return
                    }
                    // 兼容旧后端：首轮请求 photos-index 不存在时，自动回退 legacy 分页方案。
                    if (
                        !useLegacyList &&
                        page == 1 &&
                        (result.exception is ApiException.NotFound || result.exception is ApiException.BadRequest)
                    ) {
                        useLegacyList = true
                        page = 1
                        totalFromApi = 0
                        continue
                    }
                    uiState = uiState.copy(
                        cloudIndexTotalPhotos = cloudIndexCache.size,
                        message = "加载云端索引失败: ${result.exception.message}"
                    )
                    return
                }
            }
        }

        if (totalFromApi <= 0) {
            totalFromApi = cloudIndexCache.size
        }
        uiState = uiState.copy(cloudIndexTotalPhotos = totalFromApi.coerceAtLeast(cloudIndexCache.size))
    }

    /**
     * 基于本地全量 + 云端全量轻量索引，构建稳定滑块索引。
     */
    private fun rebuildGalleryIndexItems() {
        uiState = uiState.copy(
            galleryIndexItems = buildGalleryIndexItems()
        )
    }

    private fun buildGalleryIndexItems(): List<GalleryIndexItem> {
        val localByKey = LinkedHashMap<String, LocalPhotoItem>()
        localPhotoCache.forEach { local ->
            localByKey.putIfAbsent(
                buildMatchKey(local.mediaType, local.fileName, local.fileSize, local.modifiedTs),
                local
            )
        }

        val cloudByKey = LinkedHashMap<String, PhotoItem>()
        cloudIndexCache.forEach { cloud ->
            cloudByKey.putIfAbsent(
                buildMatchKey(cloud.mediaType, cloud.fileName, cloud.fileSize, cloud.modifiedTs),
                cloud
            )
        }

        val allKeys = LinkedHashSet<String>()
        allKeys.addAll(localByKey.keys)
        allKeys.addAll(cloudByKey.keys)

        return allKeys.mapNotNull { key ->
            val local = localByKey[key]
            val cloud = cloudByKey[key]
            when {
                local != null && cloud != null -> GalleryIndexItem(
                    matchKey = key,
                    modifiedTs = maxOf(local.modifiedTs, cloud.modifiedTs),
                    cloudPhotoId = cloud.id,
                    cloudGlobalIndex = cloudGlobalIndexById[cloud.id]
                )

                local != null -> GalleryIndexItem(
                    matchKey = key,
                    modifiedTs = local.modifiedTs,
                    cloudPhotoId = null,
                    cloudGlobalIndex = null
                )

                cloud != null -> GalleryIndexItem(
                    matchKey = key,
                    modifiedTs = cloud.modifiedTs,
                    cloudPhotoId = cloud.id,
                    cloudGlobalIndex = cloudGlobalIndexById[cloud.id]
                )

                else -> null
            }
        }.sortedWith(
            compareByDescending<GalleryIndexItem> { it.modifiedTs }
                .thenBy { it.cloudGlobalIndex ?: Long.MAX_VALUE }
                .thenBy { it.matchKey }
        )
    }

    private suspend fun queryLocalGalleryPhotos(maxCount: Int = Int.MAX_VALUE): List<LocalPhotoItem> =
        withContext(Dispatchers.IO) {
            val app = getApplication<Application>()
            val canReadImages = hasImageReadPermission(app)
            val canReadVideos = hasVideoReadPermission(app)
            if (!canReadImages && !canReadVideos) {
                return@withContext emptyList()
            }

            val resolver = app.contentResolver
            val out = mutableListOf<LocalPhotoItem>()
            val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"

            if (canReadImages) {
                val imageUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                val imageProjection = arrayOf(
                    MediaStore.Images.Media._ID,
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.DATE_MODIFIED,
                    MediaStore.Images.Media.SIZE,
                    MediaStore.MediaColumns.WIDTH,
                    MediaStore.MediaColumns.HEIGHT
                )
                resolver.query(imageUri, imageProjection, null, null, sortOrder)?.use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                    val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                    val modifiedIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                    val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                    val widthIndex = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                    val heightIndex = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)

                    while (cursor.moveToNext()) {
                        val localId = cursor.getLong(idIndex)
                        val fileName = cursor.getString(nameIndex).orEmpty()
                        val modifiedTs = cursor.getLong(modifiedIndex)
                        val fileSize = cursor.getLong(sizeIndex)
                        if (fileName.isBlank() || fileSize <= 0L) continue

                        val contentUri = ContentUris.withAppendedId(imageUri, localId).toString()
                        out.add(
                            LocalPhotoItem(
                                localId = localId,
                                fileName = fileName,
                                fileSize = fileSize,
                                modifiedTs = modifiedTs,
                                contentUri = contentUri,
                                mediaType = "image",
                                durationMs = null,
                                width = if (widthIndex >= 0 && !cursor.isNull(widthIndex)) cursor.getInt(widthIndex) else null,
                                height = if (heightIndex >= 0 && !cursor.isNull(heightIndex)) cursor.getInt(heightIndex) else null
                            )
                        )
                    }
                }
            }

            if (canReadVideos) {
                val videoUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                val videoProjection = arrayOf(
                    MediaStore.Video.Media._ID,
                    MediaStore.Video.Media.DISPLAY_NAME,
                    MediaStore.Video.Media.DATE_MODIFIED,
                    MediaStore.Video.Media.SIZE,
                    MediaStore.Video.Media.DURATION,
                    MediaStore.MediaColumns.WIDTH,
                    MediaStore.MediaColumns.HEIGHT
                )
                resolver.query(videoUri, videoProjection, null, null, sortOrder)?.use { cursor ->
                    val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                    val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                    val modifiedIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
                    val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                    val durationIndex = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                    val widthIndex = cursor.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                    val heightIndex = cursor.getColumnIndex(MediaStore.MediaColumns.HEIGHT)

                    while (cursor.moveToNext()) {
                        val localId = cursor.getLong(idIndex)
                        val fileName = cursor.getString(nameIndex).orEmpty()
                        val modifiedTs = cursor.getLong(modifiedIndex)
                        val fileSize = cursor.getLong(sizeIndex)
                        if (fileName.isBlank() || fileSize <= 0L) continue

                        val contentUri = ContentUris.withAppendedId(videoUri, localId).toString()
                        out.add(
                            LocalPhotoItem(
                                localId = localId,
                                fileName = fileName,
                                fileSize = fileSize,
                                modifiedTs = modifiedTs,
                                contentUri = contentUri,
                                mediaType = "video",
                                durationMs = if (durationIndex >= 0 && !cursor.isNull(durationIndex)) cursor.getLong(durationIndex) else null,
                                width = if (widthIndex >= 0 && !cursor.isNull(widthIndex)) cursor.getInt(widthIndex) else null,
                                height = if (heightIndex >= 0 && !cursor.isNull(heightIndex)) cursor.getInt(heightIndex) else null
                            )
                        )
                    }
                }
            }

            out.sortedWith(
                compareByDescending<LocalPhotoItem> { it.modifiedTs }
                    .thenBy { it.mediaType }
                    .thenBy { it.localId }
            ).take(maxCount)
        }

    private fun buildUnifiedGalleryPhotos(): List<UnifiedPhotoItem> {
        val localByKey = LinkedHashMap<String, LocalPhotoItem>()
        localPhotoCache.forEach { local ->
            localByKey.putIfAbsent(
                buildMatchKey(local.mediaType, local.fileName, local.fileSize, local.modifiedTs),
                local
            )
        }

        // 当前已加载云端窗口：仅使用窗口数据渲染照片墙，避免“索引层”直接污染列表状态。
        val cloudByKey = LinkedHashMap<String, PhotoItem>()
        cloudPhotoCache.forEach { cloud ->
            cloudByKey.putIfAbsent(
                buildMatchKey(cloud.mediaType, cloud.fileName, cloud.fileSize, cloud.modifiedTs),
                cloud
            )
        }

        val allKeys = LinkedHashSet<String>()
        allKeys.addAll(localByKey.keys)
        allKeys.addAll(cloudByKey.keys)

        return allKeys.mapNotNull { key ->
            val local = localByKey[key]
            val cloudVisible = cloudByKey[key]
            when {
                local != null && cloudVisible != null -> UnifiedPhotoItem(
                    uid = "both-${cloudVisible.id}-${local.localId}",
                    matchKey = key,
                    fileName = cloudVisible.fileName.ifBlank { local.fileName },
                    fileSize = cloudVisible.fileSize,
                    modifiedTs = maxOf(cloudVisible.modifiedTs, local.modifiedTs),
                    localUri = local.contentUri,
                    cloudPath = cloudVisible.path,
                    cloudPhotoId = cloudVisible.id,
                    cloudGlobalIndex = cloudGlobalIndexById[cloudVisible.id],
                    mediaType = cloudVisible.mediaType.ifBlank { local.mediaType },
                    durationMs = cloudVisible.durationMs ?: local.durationMs,
                    width = cloudVisible.width ?: local.width,
                    height = cloudVisible.height ?: local.height,
                    syncStatus = SyncStatus.BOTH
                )

                local != null -> UnifiedPhotoItem(
                    uid = "local-${local.localId}",
                    matchKey = key,
                    fileName = local.fileName,
                    fileSize = local.fileSize,
                    modifiedTs = local.modifiedTs,
                    localUri = local.contentUri,
                    cloudPath = null,
                    cloudPhotoId = null,
                    cloudGlobalIndex = null,
                    mediaType = local.mediaType,
                    durationMs = local.durationMs,
                    width = local.width,
                    height = local.height,
                    syncStatus = SyncStatus.LOCAL_ONLY
                )

                cloudVisible != null -> UnifiedPhotoItem(
                    uid = "cloud-${cloudVisible.id}",
                    matchKey = key,
                    fileName = cloudVisible.fileName,
                    fileSize = cloudVisible.fileSize,
                    modifiedTs = cloudVisible.modifiedTs,
                    localUri = null,
                    cloudPath = cloudVisible.path,
                    cloudPhotoId = cloudVisible.id,
                    cloudGlobalIndex = cloudGlobalIndexById[cloudVisible.id],
                    mediaType = cloudVisible.mediaType,
                    durationMs = cloudVisible.durationMs,
                    width = cloudVisible.width,
                    height = cloudVisible.height,
                    syncStatus = SyncStatus.CLOUD_ONLY
                )

                else -> null
            }
        }.sortedWith(
            compareByDescending<UnifiedPhotoItem> { it.modifiedTs }
                .thenBy { it.matchKey }
                .thenBy { it.uid }
        )
    }

    private fun buildMatchKey(mediaType: String, fileName: String, fileSize: Long, modifiedTs: Long): String {
        val normalizedName = fileName.trim().lowercase()
        val normalizedMediaType = mediaType.trim().lowercase().ifBlank { "image" }
        val normalizedTs = if (modifiedTs > 10_000_000_000L) modifiedTs / 1000 else modifiedTs
        return "$normalizedMediaType|$normalizedName|$fileSize|$normalizedTs"
    }

    private fun requireAuthToken(): String? {
        val token = uiState.authToken
        if (token.isNullOrBlank()) {
            uiState = uiState.copy(message = "登录状态已失效，请重新登录")
            return null
        }
        return token
    }

    private suspend fun restorePersistedState() {
        val savedServerUrl = authDataStore.serverUrl.first()
        if (!savedServerUrl.isNullOrBlank()) {
            val normalized = ApiConfig.setBaseUrl(savedServerUrl)
            uiState = uiState.copy(serverUrl = normalized.removeSuffix("/"))
        }

        val savedToken = authDataStore.token.first()
        if (savedToken.isNullOrBlank()) {
            return
        }

        when (val meResult = repository.adminMe(savedToken)) {
            is Result.Success -> {
                authDataStore.saveAuth(savedToken, meResult.data)
                uiState = uiState.copy(
                    isLoggedIn = true,
                    authToken = savedToken,
                    currentUser = meResult.data,
                    message = "已恢复登录：${meResult.data.username}"
                )
                loadBackupServerStatus()
                refreshBackupBuckets()
                loadAlbumRoots(forceRefresh = true)
            }
            is Result.Error -> {
                clearAuthState("登录状态已过期，请重新登录")
            }
        }
    }

    private fun handleAdminError(prefix: String, exception: ApiException) {
        if (exception is ApiException.Unauthorized) {
            viewModelScope.launch {
                clearAuthState("登录状态已失效，请重新登录")
            }
            return
        }
        uiState = uiState.copy(message = "$prefix: ${exception.message}")
    }

    private suspend fun clearAuthState(message: String) {
        authDataStore.clearAuth()
        BackupScheduler.setPeriodicBackupEnabled(getApplication(), false)
        stopScanProgressMonitor()
        searchSuggestionJob?.cancel()
        searchQueryJob?.cancel()
        galleryRebuildJob?.cancel()
        pendingCloudTotalHint = 0
        cloudPhotoCache.clear()
        cloudIndexCache.clear()
        cloudDayCountCache.clear()
        cloudGlobalIndexById.clear()
        loadedCloudRanges.clear()
        inflightCloudRanges.clear()
        localPhotoCache.clear()
        uiState = uiState.copy(
            loading = false,
            pullRefreshing = false,
            loadingMore = false,
            albumLoading = false,
            albumLoadingMore = false,
            isLoggedIn = false,
            authToken = null,
            currentUser = null,
            galleryPhotos = emptyList(),
            galleryIndexItems = emptyList(),
            cloudIndexTotalPhotos = 0,
            nextPage = 1,
            prevPage = 0,
            hasMore = true,
            hasMoreNewer = false,
            timelineMinDay = null,
            timelineMaxDay = null,
            timelineDays = emptyList(),
            timelineTotalPhotos = 0,
            unifiedTimelineDays = emptyList(),
            unifiedTimelineTotalPhotos = 0,
            timelineSeeking = false,
            timelineSeekTargetDay = null,
            pendingSeekCloudPhotoId = null,
            searchKeyword = "",
            searchSelectedTags = emptyList(),
            searchTagSuggestions = emptyList(),
            searchTagSourceFilter = TagSourceFilter.ALL,
            searchLoading = false,
            searchResults = emptyList(),
            searchMessage = "",
            albumRoots = emptyList(),
            selectedAlbumRootId = null,
            albumCurrentFolder = "",
            albumParentFolder = null,
            albumBreadcrumbs = emptyList(),
            albumChildren = emptyList(),
            albumPhotos = emptyList(),
            albumNextPage = 1,
            albumHasMore = true,
            scanJobs = emptyList(),
            scanStarting = false,
            roots = emptyList(),
            scanSettings = null,
            backupStatus = null,
            backupRunning = false,
            backupCurrentFile = "",
            backupUploadedCount = 0,
            backupTotalCount = 0,
            backupFailedCount = 0,
            backupUploadedBytes = 0L,
            backupSpeedBytesPerSec = 0L,
            message = message
        )
    }

    /**
     * 静默刷新扫描概览，避免实时轮询时频繁弹错误提示。
     */
    private suspend fun refreshScanOverviewSilently() {
        val token = uiState.authToken ?: return

        when (val rootsResult = repository.listRoots(token)) {
            is Result.Success -> {
                uiState = uiState.copy(roots = rootsResult.data)
            }

            is Result.Error -> {
                if (rootsResult.exception is ApiException.Unauthorized) {
                    clearAuthState("登录状态已失效，请重新登录")
                    return
                }
            }
        }

        when (val jobsResult = repository.listScanJobs(token)) {
            is Result.Success -> {
                uiState = uiState.copy(scanJobs = jobsResult.data)
            }

            is Result.Error -> {
                if (jobsResult.exception is ApiException.Unauthorized) {
                    clearAuthState("登录状态已失效，请重新登录")
                }
            }
        }
    }

    private fun isScanRootConflict(existingRoot: String?, requestRoot: String?): Boolean {
        // null 表示按“所有目录”扫描，与任意目录任务都冲突。
        return when {
            existingRoot.isNullOrBlank() -> true
            requestRoot.isNullOrBlank() -> true
            else -> existingRoot == requestRoot
        }
    }

    /**
     * 设置当前用户（用于恢复登录状态）
     */
    fun setCurrentUser(token: String, user: AdminMeResponse) {
        viewModelScope.launch {
            authDataStore.saveAuth(token, user)
            ensurePeriodicBackupRegistration()
        }
        uiState = uiState.copy(
            isLoggedIn = true,
            authToken = token,
            currentUser = user
        )
    }
}
