package com.example.photoapp.data.repository

import android.util.Log
import com.example.photoapp.data.api.ApiConfig
import com.example.photoapp.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.ResponseBody
import org.json.JSONObject
import retrofit2.Response
import java.io.File

/**
 * API 异常
 */
sealed class ApiException(message: String) : Exception(message) {
    class Unauthorized(message: String = "未授权，请重新登录") : ApiException(message)
    class NotFound(message: String = "资源不存在") : ApiException(message)
    class Conflict(message: String) : ApiException(message)
    class BadRequest(message: String) : ApiException(message)
    class ServerError(code: Int, message: String) : ApiException("服务器错误 ($code): $message")
    class NetworkError(message: String) : ApiException("网络错误: $message")
}

/**
 * Repository 结果封装
 */
sealed class Result<out T> {
    data class Success<T>(val data: T) : Result<T>()
    data class Error(val exception: ApiException) : Result<Nothing>()
}

/**
 * 照片数据仓库 - 完整后端适配
 */
class PhotoRepository {

    private val TAG = "PhotoRepository"
    // 注意：服务器地址可在运行时切换，不能缓存旧的 Retrofit 实例。
    private val api: com.example.photoapp.data.api.PhotoApi
        get() = ApiConfig.getPhotoApi()

    // ==================== 公共 API ====================

    /**
     * 健康检查
     */
    suspend fun healthCheck(): Result<HealthResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.healthCheck() }
    }

    /**
     * 扫描照片（公共用户）
     */
    suspend fun scanPhotos(rootPath: String? = null): Result<ScanResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.scanPhotos(ScanRequest(rootPath)) }
    }

    /**
     * 列出照片（公共用户）
     */
    suspend fun listPhotos(page: Int = 1, pageSize: Int = 30): Result<PhotoListResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.listPhotos(page, pageSize) }
    }

    // ==================== 管理员 API ====================

    /**
     * 管理员登录
     */
    suspend fun adminLogin(username: String, password: String): Result<AdminLoginResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.adminLogin(AdminLoginRequest(username, password)) }
    }

    /**
     * 获取当前用户信息
     */
    suspend fun adminMe(token: String): Result<AdminMeResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.adminMe(ApiConfig.buildAuthHeader(token)) }
    }

    /**
     * HEIC 工具状态
     */
    suspend fun heicTools(token: String): Result<HeicToolStatusResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.heicTools(ApiConfig.buildAuthHeader(token)) }
    }

    /**
     * 读取备份状态
     */
    suspend fun backupStatus(token: String): Result<BackupStatusResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.backupStatus(ApiConfig.buildAuthHeader(token)) }
    }

    /**
     * 上传备份文件
     */
    suspend fun backupUpload(
        token: String,
        file: File,
        relativePath: String?,
        modifiedTs: Long?,
        albumName: String?
    ): Result<BackupUploadResponse> = withContext(Dispatchers.IO) {
        val requestBody = file.asRequestBody("application/octet-stream".toMediaTypeOrNull())
        safeApiCall {
            api.backupUpload(
                auth = ApiConfig.buildAuthHeader(token),
                fileNameHeader = file.name,
                relativePath = relativePath,
                modifiedTs = modifiedTs,
                albumName = albumName,
                fileName = file.name,
                body = requestBody
            )
        }
    }

    /**
     * 系统信息
     */
    suspend fun systemInfo(token: String): Result<SystemInfoResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.systemInfo(ApiConfig.buildAuthHeader(token)) }
    }

    /**
     * 开始扫描任务
     */
    suspend fun adminScan(token: String, rootPath: String? = null): Result<ScanJobItem> = withContext(Dispatchers.IO) {
        safeApiCall { api.adminScan(ApiConfig.buildAuthHeader(token), ScanRequest(rootPath)) }
    }

    /**
     * 列出扫描任务
     */
    suspend fun listScanJobs(token: String, limit: Int = 20): Result<List<ScanJobItem>> = withContext(Dispatchers.IO) {
        safeApiCall { api.listScanJobs(ApiConfig.buildAuthHeader(token), limit) }
    }

    /**
     * 获取扫描任务详情
     */
    suspend fun getScanJob(token: String, jobId: String): Result<ScanJobItem> = withContext(Dispatchers.IO) {
        safeApiCall { api.getScanJob(ApiConfig.buildAuthHeader(token), jobId) }
    }

    /**
     * 停止扫描任务
     */
    suspend fun stopScanJob(token: String, jobId: String): Result<ScanJobItem> = withContext(Dispatchers.IO) {
        safeApiCall { api.stopScanJob(ApiConfig.buildAuthHeader(token), jobId) }
    }

    /**
     * 列出照片（管理员）
     */
    suspend fun adminListPhotos(
        token: String,
        page: Int = 1,
        pageSize: Int = 30,
        anchorDay: String? = null,
        anchorIndex: Long? = null,
        anchorMode: String? = null,
        tags: List<String>? = null,
        tagMatch: String? = null,
        tagSource: String? = null
    ): Result<PhotoListResponse> = withContext(Dispatchers.IO) {
        safeApiCall {
            api.adminListPhotos(
                auth = ApiConfig.buildAuthHeader(token),
                page = page,
                pageSize = pageSize,
                anchorDay = anchorDay,
                anchorIndex = anchorIndex,
                anchorMode = anchorMode,
                tags = tags,
                tagMatch = tagMatch,
                tagSource = tagSource
            )
        }
    }

    /**
     * 列出标签（管理员）
     */
    suspend fun adminListTags(
        token: String,
        q: String? = null,
        source: String? = null,
        limit: Int = 50,
        offset: Int = 0
    ): Result<List<TagItem>> = withContext(Dispatchers.IO) {
        safeApiCall {
            api.adminListTags(
                auth = ApiConfig.buildAuthHeader(token),
                q = q,
                source = source,
                limit = limit,
                offset = offset
            )
        }
    }

    /**
     * 列出照片轻量索引（管理员）
     */
    suspend fun adminListPhotosIndex(
        token: String,
        page: Int = 1,
        pageSize: Int = 500
    ): Result<PhotoIndexResponse> = withContext(Dispatchers.IO) {
        safeApiCall {
            api.adminListPhotosIndex(
                auth = ApiConfig.buildAuthHeader(token),
                page = page,
                pageSize = pageSize
            )
        }
    }

    /**
     * 获取图库时间轴（按天）
     */
    suspend fun adminPhotosTimeline(token: String, mode: String = "day"): Result<PhotoTimelineResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.adminPhotosTimeline(ApiConfig.buildAuthHeader(token), mode) }
    }

    /**
     * 获取图库轻量按天索引（用于滑块）
     */
    suspend fun adminPhotosDayIndex(token: String): Result<PhotoDayIndexResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.adminPhotosDayIndex(ApiConfig.buildAuthHeader(token)) }
    }

    /**
     * 按全局索引窗口加载云端照片
     */
    suspend fun adminPhotosWindow(
        token: String,
        start: Int,
        limit: Int
    ): Result<PhotoWindowResponse> = withContext(Dispatchers.IO) {
        safeApiCall {
            api.adminPhotosWindow(
                auth = ApiConfig.buildAuthHeader(token),
                start = start,
                limit = limit
            )
        }
    }

    /**
     * 列出相册根目录
     */
    suspend fun albumRoots(token: String): Result<List<AlbumRootItem>> = withContext(Dispatchers.IO) {
        safeApiCall { api.albumRoots(ApiConfig.buildAuthHeader(token)) }
    }

    /**
     * 按目录浏览相册
     */
    suspend fun albumFolder(
        token: String,
        rootId: Long,
        folder: String? = null,
        page: Int = 1,
        pageSize: Int = 60
    ): Result<AlbumFolderResponse> = withContext(Dispatchers.IO) {
        safeApiCall {
            api.albumFolder(
                auth = ApiConfig.buildAuthHeader(token),
                rootId = rootId,
                folder = folder,
                page = page,
                pageSize = pageSize
            )
        }
    }

    /**
     * 获取地图照片点位
     */
    suspend fun mapPhotos(
        token: String,
        minLng: Double,
        minLat: Double,
        maxLng: Double,
        maxLat: Double,
        limit: Int? = null,
        zoom: Double? = null
    ): Result<GeoPhotoResponse> = withContext(Dispatchers.IO) {
        safeApiCall {
            api.mapPhotos(
                ApiConfig.buildAuthHeader(token),
                minLng, minLat, maxLng, maxLat, limit, zoom
            )
        }
    }

    /**
     * 获取单张照片 EXIF/元信息
     */
    suspend fun adminPhotoMeta(token: String, path: String): Result<PhotoMetaResponse> = withContext(Dispatchers.IO) {
        safeApiCall {
            api.adminPhotoMeta(
                auth = ApiConfig.buildAuthHeader(token),
                path = path
            )
        }
    }

    /**
     * 列出扫描目录
     */
    suspend fun listRoots(token: String): Result<List<RootItem>> = withContext(Dispatchers.IO) {
        safeApiCall { api.listRoots(ApiConfig.buildAuthHeader(token)) }
    }

    /**
     * 添加扫描目录
     */
    suspend fun addRoot(token: String, rootPath: String): Result<RootItem> = withContext(Dispatchers.IO) {
        safeApiCall { api.addRoot(ApiConfig.buildAuthHeader(token), RootCreateRequest(rootPath)) }
    }

    /**
     * 删除扫描目录
     */
    suspend fun deleteRoot(token: String, rootId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        safeApiCall { api.deleteRoot(ApiConfig.buildAuthHeader(token), rootId) }
    }

    /**
     * 获取扫描设置
     */
    suspend fun getScanSettings(token: String): Result<ScanSettingResponse> = withContext(Dispatchers.IO) {
        safeApiCall { api.getScanSettings(ApiConfig.buildAuthHeader(token)) }
    }

    /**
     * 更新扫描设置
     */
    suspend fun updateScanSettings(
        token: String,
        enabled: Boolean? = null,
        intervalSecs: Long? = null
    ): Result<ScanSettingResponse> = withContext(Dispatchers.IO) {
        safeApiCall {
            api.updateScanSettings(
                ApiConfig.buildAuthHeader(token),
                ScanSettingUpdateRequest(enabled, intervalSecs)
            )
        }
    }

    /**
     * 列出用户
     */
    suspend fun listUsers(token: String): Result<List<UserItem>> = withContext(Dispatchers.IO) {
        safeApiCall { api.listUsers(ApiConfig.buildAuthHeader(token)) }
    }

    /**
     * 创建用户
     */
    suspend fun createUser(
        token: String,
        username: String,
        password: String,
        isAdmin: Boolean? = null
    ): Result<UserItem> = withContext(Dispatchers.IO) {
        safeApiCall {
            api.createUser(
                ApiConfig.buildAuthHeader(token),
                UserCreateRequest(username, password, isAdmin)
            )
        }
    }

    /**
     * 更新用户密码
     */
    suspend fun updateUserPassword(token: String, userId: Long, password: String): Result<Unit> = withContext(Dispatchers.IO) {
        safeApiCall {
            api.updateUserPassword(
                ApiConfig.buildAuthHeader(token),
                userId,
                PasswordUpdateRequest(password)
            )
        }
    }

    // ==================== 私有方法 ====================

    /**
     * 安全的 API 调用封装
     */
    private suspend fun <T> safeApiCall(call: suspend () -> Response<T>): Result<T> {
        return try {
            val response = call()
            when {
                response.isSuccessful -> {
                    val body = response.body()
                    if (body != null) {
                        Result.Success(body)
                    } else {
                        Result.Error(ApiException.ServerError(response.code(), "响应体为空"))
                    }
                }
                response.code() == 401 -> {
                    val message = parseErrorMessage(response)
                    Result.Error(ApiException.Unauthorized(message))
                }
                response.code() == 404 -> {
                    val message = parseErrorMessage(response)
                    Result.Error(ApiException.NotFound(message))
                }
                response.code() == 409 -> {
                    val message = parseErrorMessage(response)
                    Result.Error(ApiException.Conflict(message))
                }
                response.code() == 400 -> {
                    val message = parseErrorMessage(response)
                    Result.Error(ApiException.BadRequest(message))
                }
                else -> {
                    val message = parseErrorMessage(response)
                    Result.Error(ApiException.ServerError(response.code(), message))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "API call failed", e)
            Result.Error(ApiException.NetworkError(e.message ?: "未知网络错误"))
        }
    }

    /**
     * 解析错误消息
     */
    private fun <T> parseErrorMessage(response: Response<T>): String {
        return try {
            val errorBody = response.errorBody()?.string()
            if (!errorBody.isNullOrBlank()) {
                // 尝试解析 JSON 错误
                val json = JSONObject(errorBody)
                json.optString("message", errorBody)
            } else {
                response.message() ?: "未知错误"
            }
        } catch (e: Exception) {
            response.message() ?: "未知错误"
        }
    }
}
