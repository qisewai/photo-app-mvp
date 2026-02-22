package com.example.photoapp.data.model

import com.google.gson.annotations.SerializedName

/**
 * 管理员登录请求
 */
data class AdminLoginRequest(
    val username: String,
    val password: String
)

/**
 * 管理员登录响应
 */
data class AdminLoginResponse(
    val token: String,
    @SerializedName("expires_at") val expiresAt: Long
)

/**
 * 当前用户信息响应
 */
data class AdminMeResponse(
    @SerializedName("user_id") val userId: Long,
    val username: String,
    @SerializedName("is_admin") val isAdmin: Boolean,
    @SerializedName("expires_at") val expiresAt: Long
)

/**
 * HEIC 工具状态
 */
data class HeicToolStatusResponse(
    val available: Boolean,
    val tools: List<String>
)

/**
 * 扫描响应
 */
data class ScanResponse(
    @SerializedName("scanned_files") val scannedFiles: Int,
    // 后端已切换为 media_files，alternate 兼容历史字段名。
    @SerializedName(value = "media_files", alternate = ["image_files"]) val mediaFiles: Int
)

/**
 * 扫描任务
 */
data class ScanJobItem(
    @SerializedName("job_id") val jobId: String,
    @SerializedName("user_id") val userId: Long,
    val trigger: String, // "manual" | "auto"
    val status: String, // "queued" | "running" | "success" | "failed" | "stopped"
    @SerializedName("root_path") val rootPath: String?,
    @SerializedName("queued_at") val queuedAt: Long,
    @SerializedName("started_at") val startedAt: Long?,
    @SerializedName("finished_at") val finishedAt: Long?,
    @SerializedName("current_file") val currentFile: String?,
    @SerializedName("scanned_files") val scannedFiles: Int,
    // 后端已切换为 media_files，alternate 兼容历史字段名。
    @SerializedName(value = "media_files", alternate = ["image_files"]) val mediaFiles: Int,
    @SerializedName("indexed_files") val indexedFiles: Int,
    @SerializedName("updated_files") val updatedFiles: Int,
    @SerializedName("removed_files") val removedFiles: Int,
    @SerializedName("deduped_files") val dedupedFiles: Int,
    @SerializedName("stop_requested") val stopRequested: Boolean,
    @SerializedName("stop_requested_at") val stopRequestedAt: Long?,
    @SerializedName("error_message") val errorMessage: String?
) {
    fun isActive(): Boolean = status == "queued" || status == "running"
    fun isSuccess(): Boolean = status == "success"
    fun isFailed(): Boolean = status == "failed" || status == "stopped"
}

/**
 * 标签条目
 */
data class TagItem(
    val id: Long,
    val name: String,
    val source: String // "manual" | "location"
)

/**
 * 照片条目 - 更新与后端一致
 */
data class PhotoItem(
    val id: Long,
    @SerializedName("file_name") val fileName: String,
    @SerializedName("file_size") val fileSize: Long,
    @SerializedName("modified_ts") val modifiedTs: Long,
    val path: String,
    @SerializedName("media_type") val mediaType: String = "image",
    @SerializedName("duration_ms") val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val tags: List<TagItem> = emptyList(),
    @SerializedName("location_label") val locationLabel: String? = null
)

/**
 * 照片列表响应 - 更新与后端一致
 */
data class PhotoListResponse(
    val page: Int,
    @SerializedName("page_size") val pageSize: Int,
    val items: List<PhotoItem>
)

/**
 * 照片轻量索引响应（用于滑块全量定位）
 */
data class PhotoIndexResponse(
    val page: Int,
    @SerializedName("page_size") val pageSize: Int,
    val total: Int,
    val items: List<PhotoItem>
)

/**
 * 时间轴日期桶（按天）
 */
data class PhotoTimelineDayItem(
    val day: String, // yyyy-MM-dd
    val count: Int, // 当天照片数量
    @SerializedName("start_index") val startIndex: Long? = null // 该日期云端起始全局序号（0=最新）
)

/**
 * 照片时间轴响应
 */
data class PhotoTimelineResponse(
    @SerializedName("min_day") val minDay: String?,
    @SerializedName("max_day") val maxDay: String?,
    val days: List<PhotoTimelineDayItem>,
    @SerializedName("total_photos") val totalPhotos: Int
)

/**
 * 云端按天索引条目
 */
data class PhotoDayIndexItem(
    val day: String, // yyyy-MM-dd
    val count: Int, // 当天云端照片数量
    @SerializedName("start_index") val startIndex: Long? = null // 该日期云端起始全局序号（0=最新）
)

/**
 * 云端按天索引响应（轻量，用于滑块时间轴）
 */
data class PhotoDayIndexResponse(
    @SerializedName("min_day") val minDay: String?,
    @SerializedName("max_day") val maxDay: String?,
    val days: List<PhotoDayIndexItem>,
    @SerializedName("total_photos") val totalPhotos: Int
)

/**
 * 云端窗口照片条目（按全局索引窗口返回）
 */
data class PhotoWindowItem(
    @SerializedName("global_index") val globalIndex: Long, // 全局序号（0=最新）
    val id: Long,
    @SerializedName("file_name") val fileName: String,
    @SerializedName("file_size") val fileSize: Long,
    @SerializedName("modified_ts") val modifiedTs: Long,
    val path: String,
    @SerializedName("media_type") val mediaType: String = "image",
    @SerializedName("duration_ms") val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null
)

/**
 * 云端窗口照片响应
 */
data class PhotoWindowResponse(
    val start: Int,
    val limit: Int,
    val total: Int,
    val items: List<PhotoWindowItem>
)

/**
 * 照片 EXIF/元信息
 */
data class PhotoMetaResponse(
    @SerializedName("media_type") val mediaType: String? = null,
    @SerializedName("file_name") val fileName: String,
    val path: String,
    @SerializedName("file_size") val fileSize: Long,
    @SerializedName("modified_ts") val modifiedTs: Long,
    @SerializedName("duration_ms") val durationMs: Long? = null,
    val width: Int?,
    val height: Int?,
    @SerializedName("video_codec") val videoCodec: String? = null,
    @SerializedName("audio_codec") val audioCodec: String? = null,
    val make: String?,
    val model: String?,
    @SerializedName("lens_model") val lensModel: String?,
    @SerializedName("date_time_original") val dateTimeOriginal: String?,
    @SerializedName("f_number") val fNumber: String?,
    @SerializedName("exposure_time") val exposureTime: String?,
    val iso: Int?,
    @SerializedName("focal_length") val focalLength: String?,
    val orientation: String?,
    val software: String?,
    val latitude: Double?,
    val longitude: Double?
)

/**
 * 地理照片条目
 */
data class GeoPhotoItem(
    val id: Long,
    @SerializedName("file_name") val fileName: String,
    @SerializedName("file_size") val fileSize: Long,
    @SerializedName("modified_ts") val modifiedTs: Long,
    val path: String,
    @SerializedName("media_type") val mediaType: String = "image",
    @SerializedName("duration_ms") val durationMs: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val latitude: Double,
    val longitude: Double
)

/**
 * 地理照片响应
 */
data class GeoPhotoResponse(
    val items: List<GeoPhotoItem>,
    @SerializedName("total_in_bbox") val totalInBBox: Int,
    val truncated: Boolean
)

/**
 * 扫描目录
 */
data class RootItem(
    val id: Long,
    @SerializedName("root_path") val rootPath: String,
    val enabled: Boolean,
    @SerializedName("updated_at") val updatedAt: Long
)

/**
 * 扫描目录创建请求
 */
data class RootCreateRequest(
    @SerializedName("root_path") val rootPath: String
)

/**
 * 相册根目录
 */
data class AlbumRootItem(
    val id: Long,
    @SerializedName("root_path") val rootPath: String
)

/**
 * 相册面包屑
 */
data class AlbumBreadcrumbItem(
    val name: String,
    @SerializedName("relative_path") val relativePath: String
)

/**
 * 相册子目录
 */
data class AlbumChildFolderItem(
    val name: String,
    @SerializedName("relative_path") val relativePath: String,
    @SerializedName("photo_count") val photoCount: Int,
    @SerializedName("cover_path") val coverPath: String?
)

/**
 * 相册目录浏览响应
 */
data class AlbumFolderResponse(
    @SerializedName("root_id") val rootId: Long,
    @SerializedName("root_path") val rootPath: String,
    val folder: String,
    @SerializedName("parent_folder") val parentFolder: String?,
    val breadcrumbs: List<AlbumBreadcrumbItem>,
    val children: List<AlbumChildFolderItem>,
    val page: Int,
    @SerializedName("page_size") val pageSize: Int,
    @SerializedName("has_more") val hasMore: Boolean,
    val photos: List<PhotoItem>
)

/**
 * 扫描设置响应
 */
data class ScanSettingResponse(
    val enabled: Boolean,
    @SerializedName("interval_secs") val intervalSecs: Long,
    @SerializedName("next_scan_at") val nextScanAt: Long
)

/**
 * 扫描设置更新请求
 */
data class ScanSettingUpdateRequest(
    val enabled: Boolean? = null,
    @SerializedName("interval_secs") val intervalSecs: Long? = null
)

/**
 * 备份状态响应
 */
data class BackupStatusResponse(
    @SerializedName("backup_root") val backupRoot: String,
    @SerializedName("total_uploads") val totalUploads: Long,
    @SerializedName("total_upload_bytes") val totalUploadBytes: Long,
    @SerializedName("indexed_photos") val indexedPhotos: Long,
    @SerializedName("latest_upload_at") val latestUploadAt: Long?,
    @SerializedName("last_error") val lastError: String?
)

/**
 * 单文件备份上传响应
 */
data class BackupUploadResponse(
    val path: String,
    @SerializedName("file_name") val fileName: String,
    @SerializedName("file_size") val fileSize: Long,
    @SerializedName("modified_ts") val modifiedTs: Long,
    @SerializedName("content_hash") val contentHash: String,
    val deduped: Boolean
)

/**
 * 本地相册目录（bucket）信息
 */
data class BackupBucketItem(
    val bucketId: String,
    val bucketName: String,
    val photoCount: Int,
    val latestModifiedTs: Long
)

/**
 * 照片同步状态（三态）
 */
enum class SyncStatus {
    LOCAL_ONLY, // 仅存在手机端
    CLOUD_ONLY, // 仅存在云端
    BOTH // 手机端和云端都存在
}

/**
 * 本地照片条目（来自 MediaStore）
 */
data class LocalPhotoItem(
    val localId: Long, // 本地媒体库 ID
    val fileName: String, // 文件名
    val fileSize: Long, // 文件大小（字节）
    val modifiedTs: Long, // 修改时间（秒）
    val contentUri: String, // content:// 本地访问地址
    val mediaType: String, // 媒体类型（image/video）
    val durationMs: Long? = null, // 视频时长（毫秒）
    val width: Int? = null, // 媒体宽度
    val height: Int? = null // 媒体高度
)

/**
 * 统一照片条目（合并本地与云端）
 */
data class UnifiedPhotoItem(
    val uid: String, // 列表唯一 ID（用于 Compose key）
    val matchKey: String, // 跨端匹配键（文件名+大小+时间）
    val fileName: String, // 展示文件名
    val fileSize: Long, // 展示文件大小
    val modifiedTs: Long, // 展示时间（秒）
    val localUri: String?, // 本地 URI（存在则优先本地显示）
    val cloudPath: String?, // 云端 path（用于预览/原图接口）
    val cloudPhotoId: Long?, // 云端照片 ID（调试/追踪）
    val cloudGlobalIndex: Long?, // 云端全局序号（0=最新，用于滑块精确回推位置）
    val mediaType: String, // 媒体类型（image/video）
    val durationMs: Long? = null, // 视频时长（毫秒）
    val width: Int? = null, // 媒体宽度
    val height: Int? = null, // 媒体高度
    val syncStatus: SyncStatus // 同步状态三态
)

/**
 * 图库全量索引条目（仅用于滑块定位，不直接用于网格渲染）
 */
data class GalleryIndexItem(
    val matchKey: String, // 与 UnifiedPhotoItem.matchKey 对齐，作为稳定定位键
    val modifiedTs: Long, // 排序时间戳（秒）
    val cloudPhotoId: Long?, // 云端照片 ID（可空）
    val cloudGlobalIndex: Long? // 云端全局序号（0=最新，可用于后端 anchor_index）
)

/**
 * 合流后的连续日期槽位（本地+云端）
 */
data class UnifiedTimelineDaySlot(
    val day: String, // yyyy-MM-dd，按“最新->最旧”排列
    val localCount: Int, // 本地当日数量
    val cloudCount: Int, // 云端当日数量
    val totalCount: Int, // 合流总数（可为 0，用于保持日期连续）
    val cloudStartIndex: Long? // 云端该日首张在全局序列中的索引（0=最新）
)

/**
 * 用户条目
 */
data class UserItem(
    val id: Long,
    val username: String,
    @SerializedName("is_admin") val isAdmin: Boolean,
    @SerializedName("auto_scan_enabled") val autoScanEnabled: Boolean,
    @SerializedName("scan_interval_secs") val scanIntervalSecs: Long
)

/**
 * 用户创建请求
 */
data class UserCreateRequest(
    val username: String,
    val password: String,
    @SerializedName("is_admin") val isAdmin: Boolean? = null
)

/**
 * 密码更新请求
 */
data class PasswordUpdateRequest(
    val password: String
)

/**
 * 磁盘信息
 */
data class SystemDiskInfo(
    val name: String,
    @SerializedName("mount_point") val mountPoint: String,
    @SerializedName("file_system") val fileSystem: String,
    @SerializedName("total_bytes") val totalBytes: Long,
    @SerializedName("available_bytes") val availableBytes: Long,
    @SerializedName("used_bytes") val usedBytes: Long
)

/**
 * 系统信息响应
 */
data class SystemInfoResponse(
    val hostname: String,
    @SerializedName("os_name") val osName: String,
    @SerializedName("os_version") val osVersion: String,
    @SerializedName("kernel_version") val kernelVersion: String,
    @SerializedName("uptime_secs") val uptimeSecs: Long,
    @SerializedName("cpu_cores") val cpuCores: Int,
    @SerializedName("cpu_usage_percent") val cpuUsagePercent: Float,
    @SerializedName("total_memory_bytes") val totalMemoryBytes: Long,
    @SerializedName("used_memory_bytes") val usedMemoryBytes: Long,
    @SerializedName("total_swap_bytes") val totalSwapBytes: Long,
    @SerializedName("used_swap_bytes") val usedSwapBytes: Long,
    @SerializedName("process_memory_bytes") val processMemoryBytes: Long,
    @SerializedName("process_virtual_memory_bytes") val processVirtualMemoryBytes: Long,
    @SerializedName("process_cpu_usage_percent") val processCpuUsagePercent: Float,
    val disks: List<SystemDiskInfo>
)

/**
 * 健康检查响应
 */
data class HealthResponse(
    val status: String
)

/**
 * 扫描请求
 */
data class ScanRequest(
    @SerializedName("root_path") val rootPath: String? = null
)

/**
 * 照片列表查询参数
 */
data class PhotoListQuery(
    val page: Int = 1,
    @SerializedName("page_size") val pageSize: Int = 30,
    @SerializedName("anchor_day") val anchorDay: String? = null,
    @SerializedName("anchor_mode") val anchorMode: String? = null
)

/**
 * 地图照片查询参数
 */
data class MapPhotoQuery(
    @SerializedName("min_lng") val minLng: Double,
    @SerializedName("min_lat") val minLat: Double,
    @SerializedName("max_lng") val maxLng: Double,
    @SerializedName("max_lat") val maxLat: Double,
    val limit: Int? = null,
    val zoom: Double? = null
)

/**
 * 照片分组模式
 */
enum class GroupMode(val label: String) {
    NONE("无"),
    DAY("按天"),
    WEEK("按周"),
    MONTH("按月"),
    YEAR("按年")
}

/**
 * 预览尺寸
 */
enum class PreviewSize(val value: String) {
    THUMB("thumb"),
    VIEWER("viewer")
}
