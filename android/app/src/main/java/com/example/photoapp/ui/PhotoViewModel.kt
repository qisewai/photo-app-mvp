package com.example.photoapp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.photoapp.data.ApiConfig
import com.example.photoapp.data.PhotoItem
import com.example.photoapp.data.PhotoRepository
import kotlinx.coroutines.launch

enum class GroupMode(val label: String) {
    NONE("不分组"), // 不按时间分组
    DAY("按天"), // 按天分组
    WEEK("按周"), // 按周分组
    MONTH("按月"), // 按月分组
    YEAR("按年") // 按年分组
}

data class PhotoUiState(
    val loading: Boolean = false, // 是否正在初始化加载
    val loadingMore: Boolean = false, // 是否正在下滑分页加载
    val photos: List<PhotoItem> = emptyList(), // 已加载照片列表
    val message: String = "", // 页面提示信息
    val serverUrl: String = ApiConfig.currentBaseUrl.removeSuffix("/"), // 当前后端地址提示
    val pageSize: Int = 60, // 每页加载数量
    val nextPage: Int = 1, // 下一次请求页码
    val hasMore: Boolean = true, // 是否还有更多数据
    val groupMode: GroupMode = GroupMode.NONE // 当前分组方式
)

class PhotoViewModel(
    private val repository: PhotoRepository = PhotoRepository() // 数据仓库
) : ViewModel() {

    var uiState by mutableStateOf(PhotoUiState())
        private set

    init {
        refresh()
    }

    fun updateServerUrl(rawUrl: String) {
        val normalized = ApiConfig.setBaseUrl(rawUrl)
        uiState = uiState.copy(
            serverUrl = normalized.removeSuffix("/"),
            message = "后端地址已更新为：${normalized.removeSuffix("/")}"
        )
        refresh()
    }

    fun changeGroupMode(mode: GroupMode) {
        uiState = uiState.copy(
            groupMode = mode,
            message = "分组方式已切换为：${mode.label}"
        )
    }

    fun refresh() {
        if (uiState.loading) {
            return
        }
        uiState = uiState.copy(
            loading = true,
            loadingMore = false,
            photos = emptyList(),
            nextPage = 1,
            hasMore = true,
            message = "正在加载照片墙..."
        )
        viewModelScope.launch {
            fetchPage(page = 1, initialLoad = true)
        }
    }

    fun loadNextPage() {
        if (uiState.loading || uiState.loadingMore || !uiState.hasMore) {
            return
        }

        val page = uiState.nextPage
        uiState = uiState.copy(
            loadingMore = true,
            message = "正在加载第 $page 页..."
        )

        viewModelScope.launch {
            fetchPage(page = page, initialLoad = false)
        }
    }

    fun scanDefaultDir() {
        if (uiState.loading) {
            return
        }

        viewModelScope.launch {
            uiState = uiState.copy(loading = true, message = "正在扫描目录...")
            runCatching {
                repository.scan(baseUrl = ApiConfig.currentBaseUrl, rootPath = null)
            }.onSuccess { response ->
                uiState = uiState.copy(
                    loading = false,
                    message = "扫描完成: 文件 ${response.scanned_files}，图片 ${response.image_files}"
                )
                refresh()
            }.onFailure { error ->
                uiState = uiState.copy(
                    loading = false,
                    message = "扫描失败: ${error.message ?: "未知错误"}"
                )
            }
        }
    }

    private suspend fun fetchPage(page: Int, initialLoad: Boolean) {
        runCatching {
            repository.fetchPhotos(
                baseUrl = ApiConfig.currentBaseUrl,
                page = page,
                pageSize = uiState.pageSize
            )
        }.onSuccess { items ->
            val merged = mergeUniquePhotos(oldList = uiState.photos, newList = items)
            val hasMore = items.size >= uiState.pageSize
            uiState = uiState.copy(
                loading = false,
                loadingMore = false,
                photos = merged,
                nextPage = if (hasMore) page + 1 else page,
                hasMore = hasMore,
                message = if (hasMore) {
                    "已加载 ${merged.size} 张，继续下滑加载"
                } else {
                    "已加载完成，共 ${merged.size} 张"
                }
            )
        }.onFailure { error ->
            uiState = uiState.copy(
                loading = false,
                loadingMore = false,
                message = if (initialLoad) {
                    "加载失败: ${error.message ?: "未知错误"}"
                } else {
                    "分页加载失败: ${error.message ?: "未知错误"}"
                }
            )
        }
    }

    private fun mergeUniquePhotos(oldList: List<PhotoItem>, newList: List<PhotoItem>): List<PhotoItem> {
        if (oldList.isEmpty()) {
            return newList
        }

        val existedIds = oldList.asSequence().map { it.id }.toHashSet()
        val appendList = newList.filter { item -> !existedIds.contains(item.id) }
        return oldList + appendList
    }
}
