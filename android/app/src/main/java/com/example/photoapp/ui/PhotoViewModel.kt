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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
 * 照片 UI 状态
 */
data class PhotoUiState(
    // 启动阶段是否已完成本地登录态恢复
    val authInitialized: Boolean = false,
    val loading: Boolean = false,
    val pullRefreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val galleryPhotos: List<UnifiedPhotoItem> = emptyList(), // 图库统一照片流（本地+云端）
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
    val groupMode: GroupMode = GroupMode.DAY,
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
    val roots: List<RootItem> = emptyList(),
    val scanSettings: ScanSettingResponse? = null,
    val backupStatus: BackupStatusResponse? = null,
    val backupBuckets: List<BackupBucketItem> = emptyList(),
    val selectedBackupBucketIds: Set<String> = emptySet(),
    val autoBackupEnabled: Boolean = false,
    val backupLastRunAt: Long? = null,
    val backupLastMessage: String = "",
    val backupRunning: Boolean = false
)

/**
 * 照片 ViewModel - 完整后端适配
 */
class PhotoViewModel(
    application: Application
) : AndroidViewModel(application) {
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
    // 本地照片缓存：每次 refresh 重建
    private val localPhotoCache = mutableListOf<LocalPhotoItem>()
    // 图库请求版本号：用于让新的跳转/分页请求覆盖旧请求，避免结果乱序回写。
    private var galleryRequestVersion: Long = 0L

    var uiState by mutableStateOf(PhotoUiState())
        private set

    init {
        viewModelScope.launch {
            restorePersistedState()
            restoreBackupLocalState()
            refreshBackupRunningState()
            ensurePeriodicBackupRegistration()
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
        uiState = uiState.copy(
            groupMode = mode,
            message = "分组方式已切换为：${mode.label}"
        )
    }

    fun refresh() {
        refresh(isPullRefresh = false)
    }

    fun refresh(isPullRefresh: Boolean) {
        if (uiState.loading) return
        if (!uiState.isLoggedIn) {
            cloudPhotoCache.clear()
            localPhotoCache.clear()
            uiState = uiState.copy(
                loading = false,
                pullRefreshing = false,
                loadingMore = false,
                galleryPhotos = emptyList(),
                nextPage = 1,
                prevPage = 0,
                hasMore = true,
                hasMoreNewer = false,
                timelineMinDay = null,
                timelineMaxDay = null,
                timelineDays = emptyList(),
                timelineTotalPhotos = 0,
                message = "请先登录后查看图库"
            )
            return
        }

        if (isPullRefresh && uiState.galleryPhotos.isNotEmpty()) {
            // 下拉刷新时保留当前内容，仅展示顶部刷新动画。
            uiState = uiState.copy(
                loading = false,
                pullRefreshing = true,
                loadingMore = false,
                nextPage = 1,
                prevPage = 0,
                hasMore = true,
                hasMoreNewer = false,
                message = ""
            )
        } else {
            uiState = uiState.copy(
                loading = true,
                pullRefreshing = false,
                loadingMore = false,
                galleryPhotos = emptyList(),
                nextPage = 1,
                prevPage = 0,
                hasMore = true,
                hasMoreNewer = false,
                message = ""
            )
        }
        viewModelScope.launch {
            refreshLocalGalleryCache()
            loadGalleryTimeline()
            fetchPage(
                page = 1,
                initialLoad = !isPullRefresh,
                resetCache = true,
                direction = PageLoadDirection.RESET
            )
        }
    }

    fun loadNextPage() {
        if (uiState.loading || uiState.pullRefreshing || uiState.loadingMore || !uiState.hasMore) return

        val page = uiState.nextPage
        uiState = uiState.copy(
            loadingMore = true,
            message = ""
        )
        viewModelScope.launch {
            fetchPage(
                page = page,
                initialLoad = false,
                direction = PageLoadDirection.OLDER
            )
        }
    }

    fun loadPreviousPage() {
        if (uiState.loading || uiState.pullRefreshing || uiState.loadingMore) return
        if (!uiState.hasMoreNewer || uiState.prevPage <= 0) return

        val page = uiState.prevPage
        uiState = uiState.copy(
            loadingMore = true,
            message = ""
        )
        viewModelScope.launch {
            fetchPage(
                page = page,
                initialLoad = false,
                direction = PageLoadDirection.NEWER
            )
        }
    }

    fun seekToDay(day: String) {
        if (!uiState.isLoggedIn) return
        if (uiState.loading || uiState.pullRefreshing) return
        if (day.isBlank()) return

        // 根据时间轴估算锚点所在全局页码，用于后续向上补页。
        val anchorPageHint = estimateAnchorPage(day)
        uiState = uiState.copy(
            loadingMore = true,
            message = ""
        )
        viewModelScope.launch {
            fetchPage(
                page = 1,
                initialLoad = false,
                anchorDay = day,
                anchorMode = "day",
                resetCache = true,
                direction = PageLoadDirection.SEEK,
                anchorPageHint = anchorPageHint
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
        val total = uiState.timelineTotalPhotos
        if (total <= 0) return

        val safeIndex = index.coerceIn(0, total - 1)
        val anchorPageHint = (safeIndex / uiState.pageSize.coerceAtLeast(1)) + 1
        uiState = uiState.copy(
            loadingMore = true,
            message = ""
        )
        viewModelScope.launch {
            fetchPage(
                page = 1,
                initialLoad = false,
                anchorIndex = safeIndex.toLong(),
                anchorMode = "index",
                resetCache = true,
                direction = PageLoadDirection.SEEK,
                anchorPageHint = anchorPageHint
            )
        }
    }

    private fun estimateAnchorPage(day: String): Int {
        val pageSize = uiState.pageSize.coerceAtLeast(1)
        if (uiState.timelineDays.isEmpty()) return 1
        // ISO 日期字符串可直接按字典序比较。
        val newerCount = uiState.timelineDays
            .asSequence()
            .filter { it.day > day }
            .sumOf { it.count.coerceAtLeast(0) }
        return (newerCount / pageSize) + 1
    }

    private suspend fun loadGalleryTimeline() {
        val token = uiState.authToken ?: return
        when (val result = repository.adminPhotosTimeline(token, mode = "day")) {
            is Result.Success -> {
                uiState = uiState.copy(
                    timelineMinDay = result.data.minDay,
                    timelineMaxDay = result.data.maxDay,
                    timelineDays = result.data.days,
                    timelineTotalPhotos = result.data.totalPhotos
                )
            }

            is Result.Error -> {
                if (result.exception is ApiException.Unauthorized) {
                    clearAuthState("登录状态已失效，请重新登录")
                    return
                }
                // 时间轴加载失败不阻断列表加载，保留旧数据继续浏览。
                uiState = uiState.copy(
                    message = "时间轴加载失败: ${result.exception.message}",
                    timelineTotalPhotos = 0
                )
            }
        }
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
        val result = repository.adminListPhotos(
            token = token,
            page = page,
            pageSize = uiState.pageSize,
            anchorDay = anchorDay,
            anchorIndex = anchorIndex,
            anchorMode = anchorMode
        )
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
                uiState = uiState.copy(
                    loading = false,
                    pullRefreshing = false,
                    loadingMore = false,
                    galleryPhotos = unified,
                    nextPage = nextPageValue,
                    prevPage = prevPageValue,
                    hasMore = hasMoreOlderState,
                    hasMoreNewer = hasMoreNewer,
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
                    message = when {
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
                        message = "扫描完成: 文件 ${response.scannedFiles}，图片 ${response.imageFiles}"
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
     * 开始扫描任务
     */
    fun startScan(rootPath: String? = null) {
        val token = requireAuthToken() ?: return
        viewModelScope.launch {
            uiState = uiState.copy(message = "正在启动扫描任务...")
            when (val result = repository.adminScan(token, rootPath)) {
                is Result.Success -> {
                    uiState = uiState.copy(
                        message = "扫描任务已启动: ${result.data.jobId}",
                        scanJobs = listOf(result.data) + uiState.scanJobs
                    )
                }
                is Result.Error -> {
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
                message = "未授予照片读取权限，无法读取手机相册目录"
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
            uiState = uiState.copy(message = "请先授予照片读取权限")
            return
        }
        if (uiState.selectedBackupBucketIds.isEmpty()) {
            uiState = uiState.copy(message = "请先选择需要备份的相册目录")
            return
        }

        BackupScheduler.enqueueManualBackup(app)
        uiState = uiState.copy(
            message = "已加入备份队列，稍后会在后台执行",
            backupRunning = true
        )
        viewModelScope.launch {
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
        cloudPhotoCache.clear()
        localPhotoCache.clear()
        uiState = uiState.copy(
            isLoggedIn = false,
            authToken = null,
            currentUser = null,
            pullRefreshing = false,
            galleryPhotos = emptyList(),
            nextPage = 1,
            prevPage = 0,
            hasMore = true,
            hasMoreNewer = false,
            timelineMinDay = null,
            timelineMaxDay = null,
            timelineDays = emptyList(),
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
            roots = emptyList(),
            scanSettings = null,
            backupStatus = null,
            backupRunning = false,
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
        val running = BackupScheduler.isBackupRunning(app)
        uiState = uiState.copy(backupRunning = running)
    }

    private suspend fun ensurePeriodicBackupRegistration() {
        val app = getApplication<Application>()
        val shouldEnable = uiState.isLoggedIn && uiState.autoBackupEnabled && hasPhotoReadPermission(app)
        BackupScheduler.setPeriodicBackupEnabled(app, shouldEnable)
        refreshBackupRunningState()
    }

    private suspend fun queryLocalBuckets(): List<BackupBucketItem> = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Images.Media.DATE_MODIFIED
        )
        val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"

        data class BucketAcc(
            val bucketId: String, // bucket id
            val bucketName: String, // bucket 名称
            var photoCount: Int, // 计数
            var latestTs: Long // 最近修改时间
        )

        val map = LinkedHashMap<String, BucketAcc>()
        resolver.query(uri, projection, null, null, sortOrder)?.use { cursor ->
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

    private fun appendCloudPhotos(newList: List<PhotoItem>) {
        if (newList.isEmpty()) return
        val existedIds = cloudPhotoCache.map { it.id }.toHashSet()
        newList.forEach { item ->
            if (!existedIds.contains(item.id)) {
                cloudPhotoCache.add(item)
            }
        }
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
        return UnifiedPhotoItem(
            uid = "album-cloud-${photo.id}",
            matchKey = buildMatchKey(photo.fileName, photo.fileSize, photo.modifiedTs),
            fileName = photo.fileName,
            fileSize = photo.fileSize,
            modifiedTs = photo.modifiedTs,
            localUri = null,
            cloudPath = photo.path,
            cloudPhotoId = photo.id,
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

    private suspend fun queryLocalGalleryPhotos(maxCount: Int = 2000): List<LocalPhotoItem> =
        withContext(Dispatchers.IO) {
            val app = getApplication<Application>()
            if (!hasPhotoReadPermission(app)) {
                return@withContext emptyList()
            }

            val resolver = app.contentResolver
            val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.SIZE
            )
            val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} DESC"

            val out = mutableListOf<LocalPhotoItem>()
            resolver.query(uri, projection, null, null, sortOrder)?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val modifiedIndex =
                    cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)

                while (cursor.moveToNext() && out.size < maxCount) {
                    val localId = cursor.getLong(idIndex)
                    val fileName = cursor.getString(nameIndex).orEmpty()
                    val modifiedTs = cursor.getLong(modifiedIndex)
                    val fileSize = cursor.getLong(sizeIndex)
                    if (fileName.isBlank() || fileSize <= 0L) continue

                    val contentUri = ContentUris.withAppendedId(uri, localId).toString()
                    out.add(
                        LocalPhotoItem(
                            localId = localId,
                            fileName = fileName,
                            fileSize = fileSize,
                            modifiedTs = modifiedTs,
                            contentUri = contentUri
                        )
                    )
                }
            }
            out
        }

    private fun buildUnifiedGalleryPhotos(): List<UnifiedPhotoItem> {
        val localByKey = LinkedHashMap<String, LocalPhotoItem>()
        localPhotoCache.forEach { local ->
            localByKey.putIfAbsent(buildMatchKey(local.fileName, local.fileSize, local.modifiedTs), local)
        }

        val cloudByKey = LinkedHashMap<String, PhotoItem>()
        cloudPhotoCache.forEach { cloud ->
            cloudByKey.putIfAbsent(buildMatchKey(cloud.fileName, cloud.fileSize, cloud.modifiedTs), cloud)
        }

        val allKeys = LinkedHashSet<String>()
        allKeys.addAll(localByKey.keys)
        allKeys.addAll(cloudByKey.keys)

        return allKeys.mapNotNull { key ->
            val local = localByKey[key]
            val cloud = cloudByKey[key]
            when {
                local != null && cloud != null -> UnifiedPhotoItem(
                    uid = "both-${cloud.id}-${local.localId}",
                    matchKey = key,
                    fileName = cloud.fileName.ifBlank { local.fileName },
                    fileSize = cloud.fileSize,
                    modifiedTs = maxOf(cloud.modifiedTs, local.modifiedTs),
                    localUri = local.contentUri,
                    cloudPath = cloud.path,
                    cloudPhotoId = cloud.id,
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
                    syncStatus = SyncStatus.LOCAL_ONLY
                )

                cloud != null -> UnifiedPhotoItem(
                    uid = "cloud-${cloud.id}",
                    matchKey = key,
                    fileName = cloud.fileName,
                    fileSize = cloud.fileSize,
                    modifiedTs = cloud.modifiedTs,
                    localUri = null,
                    cloudPath = cloud.path,
                    cloudPhotoId = cloud.id,
                    syncStatus = SyncStatus.CLOUD_ONLY
                )

                else -> null
            }
        }.sortedByDescending { it.modifiedTs }
    }

    private fun buildMatchKey(fileName: String, fileSize: Long, modifiedTs: Long): String {
        val normalizedName = fileName.trim().lowercase()
        val normalizedTs = if (modifiedTs > 10_000_000_000L) modifiedTs / 1000 else modifiedTs
        return "$normalizedName|$fileSize|$normalizedTs"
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
        cloudPhotoCache.clear()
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
            nextPage = 1,
            prevPage = 0,
            hasMore = true,
            hasMoreNewer = false,
            timelineMinDay = null,
            timelineMaxDay = null,
            timelineDays = emptyList(),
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
            roots = emptyList(),
            scanSettings = null,
            backupStatus = null,
            backupRunning = false,
            message = message
        )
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
