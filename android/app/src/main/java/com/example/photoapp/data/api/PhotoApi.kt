package com.example.photoapp.data.api

import com.example.photoapp.data.model.*
import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.http.*

/**
 * 照片 API 接口 - 完整后端适配
 */
interface PhotoApi {

    // ==================== 公共 API ====================

    /**
     * 健康检查
     */
    @GET("health")
    suspend fun healthCheck(): Response<HealthResponse>

    /**
     * 扫描照片（公共用户）
     */
    @POST("api/v1/scan")
    suspend fun scanPhotos(@Body request: ScanRequest): Response<ScanResponse>

    /**
     * 列出照片（公共用户）
     */
    @GET("api/v1/photos")
    suspend fun listPhotos(
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 30
    ): Response<PhotoListResponse>

    /**
     * 获取原图（公共用户）
     * 使用 @Url 允许完整 URL
     */
    @GET
    suspend fun getRawPhoto(@Url url: String): Response<okhttp3.ResponseBody>

    // ==================== 管理员 API ====================

    /**
     * 管理员登录
     */
    @POST("api/v1/admin/login")
    suspend fun adminLogin(@Body request: AdminLoginRequest): Response<AdminLoginResponse>

    /**
     * 获取当前用户信息
     */
    @GET("api/v1/admin/me")
    suspend fun adminMe(@Header("Authorization") auth: String): Response<AdminMeResponse>

    /**
     * HEIC 工具状态
     */
    @GET("api/v1/admin/heic-tools")
    suspend fun heicTools(@Header("Authorization") auth: String): Response<HeicToolStatusResponse>

    /**
     * 获取备份状态
     */
    @GET("api/v1/admin/backup/status")
    suspend fun backupStatus(@Header("Authorization") auth: String): Response<BackupStatusResponse>

    /**
     * 上传备份文件（请求体直接传文件二进制）
     */
    @POST("api/v1/admin/backup/upload")
    suspend fun backupUpload(
        @Header("Authorization") auth: String,
        @Header("X-File-Name") fileNameHeader: String? = null,
        @Query("relative_path") relativePath: String? = null,
        @Query("modified_ts") modifiedTs: Long? = null,
        @Query("album_name") albumName: String? = null,
        @Query("file_name") fileName: String? = null,
        @Body body: RequestBody
    ): Response<BackupUploadResponse>

    /**
     * 系统信息
     */
    @GET("api/v1/admin/system-info")
    suspend fun systemInfo(@Header("Authorization") auth: String): Response<SystemInfoResponse>

    /**
     * 开始扫描任务
     */
    @POST("api/v1/admin/scan")
    suspend fun adminScan(
        @Header("Authorization") auth: String,
        @Body request: ScanRequest
    ): Response<ScanJobItem>

    /**
     * 列出扫描任务
     */
    @GET("api/v1/admin/scan-jobs")
    suspend fun listScanJobs(
        @Header("Authorization") auth: String,
        @Query("limit") limit: Int = 20
    ): Response<List<ScanJobItem>>

    /**
     * 获取扫描任务详情
     */
    @GET("api/v1/admin/scan-jobs/{id}")
    suspend fun getScanJob(
        @Header("Authorization") auth: String,
        @Path("id") jobId: String
    ): Response<ScanJobItem>

    /**
     * 停止扫描任务
     */
    @POST("api/v1/admin/scan-jobs/{id}/stop")
    suspend fun stopScanJob(
        @Header("Authorization") auth: String,
        @Path("id") jobId: String
    ): Response<ScanJobItem>

    /**
     * 列出照片（管理员）
     */
    @GET("api/v1/admin/media")
    suspend fun adminListPhotos(
        @Header("Authorization") auth: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 30,
        @Query("anchor_day") anchorDay: String? = null,
        @Query("anchor_index") anchorIndex: Long? = null,
        @Query("anchor_mode") anchorMode: String? = null,
        @Query("tag") tags: List<String>? = null,
        @Query("tag_match") tagMatch: String? = null,
        @Query("tag_source") tagSource: String? = null
    ): Response<PhotoListResponse>

    /**
     * 列出标签
     */
    @GET("api/v1/admin/tags")
    suspend fun adminListTags(
        @Header("Authorization") auth: String,
        @Query("q") q: String? = null,
        @Query("source") source: String? = null,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<List<TagItem>>

    /**
     * 列出照片轻量索引（管理员）
     */
    @GET("api/v1/admin/media-index")
    suspend fun adminListPhotosIndex(
        @Header("Authorization") auth: String,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 500
    ): Response<PhotoIndexResponse>

    /**
     * 获取照片时间轴（按天）
     */
    @GET("api/v1/admin/media-timeline")
    suspend fun adminPhotosTimeline(
        @Header("Authorization") auth: String,
        @Query("mode") mode: String = "day"
    ): Response<PhotoTimelineResponse>

    /**
     * 获取轻量按天索引（管理员）
     */
    @GET("api/v1/admin/media-day-index")
    suspend fun adminPhotosDayIndex(
        @Header("Authorization") auth: String
    ): Response<PhotoDayIndexResponse>

    /**
     * 按全局索引窗口加载云端照片（管理员）
     */
    @GET("api/v1/admin/media-window")
    suspend fun adminPhotosWindow(
        @Header("Authorization") auth: String,
        @Query("start") start: Int,
        @Query("limit") limit: Int
    ): Response<PhotoWindowResponse>

    /**
     * 列出相册根目录（仅启用目录）
     */
    @GET("api/v1/admin/albums/roots")
    suspend fun albumRoots(
        @Header("Authorization") auth: String
    ): Response<List<AlbumRootItem>>

    /**
     * 按目录浏览相册
     */
    @GET("api/v1/admin/albums/folder")
    suspend fun albumFolder(
        @Header("Authorization") auth: String,
        @Query("root_id") rootId: Long,
        @Query("folder") folder: String? = null,
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 60
    ): Response<AlbumFolderResponse>

    /**
     * 获取地图照片点位
     */
    @GET("api/v1/admin/media-map")
    suspend fun mapPhotos(
        @Header("Authorization") auth: String,
        @Query("min_lng") minLng: Double,
        @Query("min_lat") minLat: Double,
        @Query("max_lng") maxLng: Double,
        @Query("max_lat") maxLat: Double,
        @Query("limit") limit: Int? = null,
        @Query("zoom") zoom: Double? = null
    ): Response<GeoPhotoResponse>

    /**
     * 获取原图（管理员）
     */
    @GET("api/v1/admin/raw")
    suspend fun adminGetRawPhoto(
        @Header("Authorization") auth: String,
        @Query("path") path: String,
        @Query("token") token: String? = null
    ): Response<okhttp3.ResponseBody>

    /**
     * 获取预览图
     */
    @GET("api/v1/admin/preview")
    suspend fun adminGetPreview(
        @Header("Authorization") auth: String,
        @Query("path") path: String,
        @Query("token") token: String? = null,
        @Query("size") size: String? = null // "thumb" or "viewer"
    ): Response<okhttp3.ResponseBody>

    /**
     * 获取照片文件元信息（EXIF）
     */
    @GET("api/v1/admin/media-meta")
    suspend fun adminPhotoMeta(
        @Header("Authorization") auth: String,
        @Query("path") path: String,
        @Query("token") token: String? = null
    ): Response<PhotoMetaResponse>

    /**
     * 列出扫描目录
     */
    @GET("api/v1/admin/roots")
    suspend fun listRoots(@Header("Authorization") auth: String): Response<List<RootItem>>

    /**
     * 添加扫描目录
     */
    @POST("api/v1/admin/roots")
    suspend fun addRoot(
        @Header("Authorization") auth: String,
        @Body request: RootCreateRequest
    ): Response<RootItem>

    /**
     * 删除扫描目录
     */
    @DELETE("api/v1/admin/roots/{id}")
    suspend fun deleteRoot(
        @Header("Authorization") auth: String,
        @Path("id") rootId: Long
    ): Response<Unit>

    /**
     * 获取扫描设置
     */
    @GET("api/v1/admin/scan-settings")
    suspend fun getScanSettings(@Header("Authorization") auth: String): Response<ScanSettingResponse>

    /**
     * 更新扫描设置
     */
    @PUT("api/v1/admin/scan-settings")
    suspend fun updateScanSettings(
        @Header("Authorization") auth: String,
        @Body request: ScanSettingUpdateRequest
    ): Response<ScanSettingResponse>

    /**
     * 列出用户
     */
    @GET("api/v1/admin/users")
    suspend fun listUsers(@Header("Authorization") auth: String): Response<List<UserItem>>

    /**
     * 创建用户
     */
    @POST("api/v1/admin/users")
    suspend fun createUser(
        @Header("Authorization") auth: String,
        @Body request: UserCreateRequest
    ): Response<UserItem>

    /**
     * 更新用户密码
     */
    @PUT("api/v1/admin/users/{id}/password")
    suspend fun updateUserPassword(
        @Header("Authorization") auth: String,
        @Path("id") userId: Long,
        @Body request: PasswordUpdateRequest
    ): Response<Unit>
}
