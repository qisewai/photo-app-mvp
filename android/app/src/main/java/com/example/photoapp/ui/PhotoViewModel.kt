package com.example.photoapp.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.photoapp.data.api.ApiConfig
import com.example.photoapp.data.local.AuthDataStore
import com.example.photoapp.data.model.*
import com.example.photoapp.data.repository.ApiException
import com.example.photoapp.data.repository.PhotoRepository
import com.example.photoapp.data.repository.Result
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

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
    val loadingMore: Boolean = false,
    val photos: List<PhotoItem> = emptyList(),
    val message: String = "",
    val serverUrl: String = ApiConfig.getBaseUrl().removeSuffix("/"),
    val pageSize: Int = 60,
    val nextPage: Int = 1,
    val hasMore: Boolean = true,
    val groupMode: GroupMode = GroupMode.DAY,
    // 新增：管理员相关状态
    val isLoggedIn: Boolean = false,
    val authToken: String? = null,
    val currentUser: AdminMeResponse? = null,
    val scanJobs: List<ScanJobItem> = emptyList(),
    val roots: List<RootItem> = emptyList(),
    val scanSettings: ScanSettingResponse? = null
)

/**
 * 照片 ViewModel - 完整后端适配
 */
class PhotoViewModel(
    application: Application
) : AndroidViewModel(application) {

    // 认证持久化：保存 token、用户信息与服务器地址
    private val authDataStore = AuthDataStore(application)
    // 数据仓库：统一封装 API 调用与错误处理
    private val repository = PhotoRepository()

    var uiState by mutableStateOf(PhotoUiState())
        private set

    init {
        viewModelScope.launch {
            restorePersistedState()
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
        if (uiState.loading) return
        if (!uiState.isLoggedIn) {
            uiState = uiState.copy(
                loading = false,
                loadingMore = false,
                photos = emptyList(),
                nextPage = 1,
                hasMore = true,
                message = "请先登录后查看图库"
            )
            return
        }

        uiState = uiState.copy(
            loading = true,
            loadingMore = false,
            photos = emptyList(),
            nextPage = 1,
            hasMore = true,
            message = ""
        )
        viewModelScope.launch {
            fetchPage(page = 1, initialLoad = true)
        }
    }

    fun loadNextPage() {
        if (uiState.loading || uiState.loadingMore || !uiState.hasMore) return

        val page = uiState.nextPage
        uiState = uiState.copy(
            loadingMore = true,
            message = ""
        )
        viewModelScope.launch {
            fetchPage(page = page, initialLoad = false)
        }
    }

    private suspend fun fetchPage(page: Int, initialLoad: Boolean) {
        val token = uiState.authToken
        if (token.isNullOrBlank()) {
            clearAuthState("登录状态已失效，请重新登录")
            return
        }
        val result = repository.adminListPhotos(token, page, uiState.pageSize)
        when (result) {
            is Result.Success -> {
                val items = result.data.items
                val merged = mergeUniquePhotos(oldList = uiState.photos, newList = items)
                val hasMore = items.size >= uiState.pageSize
                uiState = uiState.copy(
                    loading = false,
                    loadingMore = false,
                    photos = merged,
                    nextPage = if (hasMore) page + 1 else page,
                    hasMore = hasMore,
                    message = ""
                )
            }
            is Result.Error -> {
                if (result.exception is ApiException.Unauthorized) {
                    clearAuthState("登录状态已失效，请重新登录")
                    return
                }
                uiState = uiState.copy(
                    loading = false,
                    loadingMore = false,
                    message = if (initialLoad) {
                        "加载失败: ${result.exception.message}"
                    } else {
                        "分页加载失败: ${result.exception.message}"
                    }
                )
            }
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

    /**
     * 退出登录
     */
    fun logout() {
        viewModelScope.launch {
            authDataStore.clearAuth()
        }
        uiState = uiState.copy(
            isLoggedIn = false,
            authToken = null,
            currentUser = null,
            scanJobs = emptyList(),
            roots = emptyList(),
            scanSettings = null,
            message = "已退出登录"
        )
        refresh()
    }

    // ==================== 私有方法 ====================

    private fun mergeUniquePhotos(oldList: List<PhotoItem>, newList: List<PhotoItem>): List<PhotoItem> {
        if (oldList.isEmpty()) return newList

        val existedIds = oldList.map { it.id }.toHashSet()
        val appendList = newList.filter { item -> !existedIds.contains(item.id) }
        return oldList + appendList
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
        uiState = uiState.copy(
            loading = false,
            loadingMore = false,
            isLoggedIn = false,
            authToken = null,
            currentUser = null,
            scanJobs = emptyList(),
            roots = emptyList(),
            scanSettings = null,
            message = message
        )
    }

    /**
     * 设置当前用户（用于恢复登录状态）
     */
    fun setCurrentUser(token: String, user: AdminMeResponse) {
        viewModelScope.launch {
            authDataStore.saveAuth(token, user)
        }
        uiState = uiState.copy(
            isLoggedIn = true,
            authToken = token,
            currentUser = user
        )
    }
}
