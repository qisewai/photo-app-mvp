package com.example.photoapp.data.backup

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.photoapp.data.local.AuthDataStore
import com.example.photoapp.data.local.BackupDataStore
import com.example.photoapp.data.repository.ApiException
import com.example.photoapp.data.repository.PhotoRepository
import com.example.photoapp.data.repository.Result as RepoResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 后台媒体备份 Worker（图片+视频）
 */
class PhotoBackupWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    // 登录态读取：拿 token 发备份请求
    private val authDataStore = AuthDataStore(appContext)
    // 备份配置读取：选中目录与增量 checkpoint
    private val backupDataStore = BackupDataStore(appContext)
    // 网络请求仓库
    private val repository = PhotoRepository()

    override suspend fun doWork(): androidx.work.ListenableWorker.Result {
        val token = authDataStore.token.first().orEmpty()
        if (token.isBlank()) {
            saveResult("未登录，已跳过备份")
            return androidx.work.ListenableWorker.Result.success()
        }

        val selectedBuckets = backupDataStore.selectedBucketIds.first()
        if (selectedBuckets.isEmpty()) {
            saveResult("未选择备份目录，已跳过")
            return androidx.work.ListenableWorker.Result.success()
        }

        if (!hasMediaReadPermission(applicationContext)) {
            saveResult("缺少媒体读取权限，无法备份")
            return androidx.work.ListenableWorker.Result.success()
        }

        val checkpoints = backupDataStore.bucketCheckpoints.first().toMutableMap()
        val candidates = queryCandidatePhotos(selectedBuckets, checkpoints)
        if (candidates.isEmpty()) {
            saveResult("没有需要上传的新媒体")
            return androidx.work.ListenableWorker.Result.success()
        }

        var uploadedCount = 0
        var failedCount = 0
        var uploadedBytes = 0L
        val startedAtMs = System.currentTimeMillis()

        suspend fun publishProgress(currentFile: String?) {
            setProgress(
                workDataOf(
                    BackupScheduler.PROGRESS_CURRENT_FILE to (currentFile ?: ""),
                    BackupScheduler.PROGRESS_UPLOADED_COUNT to uploadedCount,
                    BackupScheduler.PROGRESS_TOTAL_COUNT to candidates.size,
                    BackupScheduler.PROGRESS_FAILED_COUNT to failedCount,
                    BackupScheduler.PROGRESS_UPLOADED_BYTES to uploadedBytes,
                    BackupScheduler.PROGRESS_ELAPSED_MS to (System.currentTimeMillis() - startedAtMs)
                )
            )
        }

        publishProgress(currentFile = null)

        for (item in candidates) {
            if (isStopped) {
                publishProgress(currentFile = null)
                saveResult("备份已停止：成功 $uploadedCount，失败 $failedCount")
                return androidx.work.ListenableWorker.Result.success()
            }
            publishProgress(currentFile = item.displayName)
            val tempFile = copyToTempFile(item)
            if (tempFile == null) {
                failedCount += 1
                publishProgress(currentFile = item.displayName)
                continue
            }
            val uploadBytes = tempFile.length().coerceAtLeast(0L)

            val relativePath = buildRelativePath(item.bucketName, item.displayName)
            val uploadResult = repository.backupUpload(
                token = token,
                file = tempFile,
                relativePath = relativePath,
                modifiedTs = item.modifiedTs,
                albumName = item.bucketName
            )
            tempFile.delete()

            when (uploadResult) {
                is RepoResult.Success -> {
                    uploadedCount += 1
                    uploadedBytes += uploadBytes
                    val oldCheckpoint = checkpoints[item.checkpointKey] ?: 0L
                    if (item.modifiedTs > oldCheckpoint) {
                        checkpoints[item.checkpointKey] = item.modifiedTs
                        // 每个成功文件都立刻写 checkpoint，确保中断后可续传。
                        backupDataStore.updateBucketCheckpoint(item.checkpointKey, item.modifiedTs)
                    }
                }

                is RepoResult.Error -> {
                    failedCount += 1
                    // 未授权时通常 token 已过期，直接失败交给上层登录恢复。
                    if (uploadResult.exception is ApiException.Unauthorized) {
                        backupDataStore.saveBackupResult(
                            System.currentTimeMillis() / 1000,
                            "备份失败：登录已失效，请重新登录"
                        )
                        publishProgress(currentFile = item.displayName)
                        return androidx.work.ListenableWorker.Result.failure()
                    }
                }
            }
            publishProgress(currentFile = item.displayName)
        }

        backupDataStore.saveBucketCheckpoints(checkpoints)
        publishProgress(currentFile = null)
        saveResult("备份完成：成功 $uploadedCount，失败 $failedCount")
        return androidx.work.ListenableWorker.Result.success()
    }

    private suspend fun queryCandidatePhotos(
        selectedBucketIds: Set<String>,
        checkpoints: Map<String, Long>
    ): List<BackupCandidatePhoto> = withContext(Dispatchers.IO) {
        if (selectedBucketIds.isEmpty()) return@withContext emptyList()
        val resolver = applicationContext.contentResolver
        val canReadImages = hasImageReadPermission(applicationContext)
        val canReadVideos = hasVideoReadPermission(applicationContext)
        if (!canReadImages && !canReadVideos) return@withContext emptyList()

        val placeholders = selectedBucketIds.joinToString(",") { "?" }
        val selection = "${MediaStore.MediaColumns.BUCKET_ID} IN ($placeholders)"
        val selectionArgs = selectedBucketIds.toTypedArray()
        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} ASC"

        val out = mutableListOf<BackupCandidatePhoto>()

        if (canReadImages) {
            val imageUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val imageProjection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.DATE_MODIFIED,
                MediaStore.Images.Media.BUCKET_ID,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME
            )
            resolver.query(imageUri, imageProjection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val displayNameIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val modifiedIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
                val bucketIdIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_ID)
                val bucketNameIndex = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)

                while (cursor.moveToNext()) {
                    val imageId = cursor.getLong(idIndex)
                    val displayName = cursor.getString(displayNameIndex) ?: continue
                    val modifiedTs = cursor.getLong(modifiedIndex)
                    val bucketId = cursor.getString(bucketIdIndex) ?: continue
                    val bucketName = cursor.getString(bucketNameIndex)?.ifBlank { "Camera" } ?: "Camera"
                    val checkpointKey = buildCheckpointKey(bucketId, "image")
                    // 兼容历史数据：若没有媒体维度 checkpoint，回退到 bucket 级别旧值。
                    val checkpoint = checkpoints[checkpointKey] ?: checkpoints[bucketId] ?: 0L
                    if (modifiedTs <= checkpoint) continue

                    val contentUri = ContentUris.withAppendedId(imageUri, imageId)
                    out.add(
                        BackupCandidatePhoto(
                            uri = contentUri.toString(),
                            bucketId = bucketId,
                            bucketName = bucketName,
                            displayName = displayName,
                            modifiedTs = modifiedTs,
                            mediaType = "image",
                            checkpointKey = checkpointKey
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
                MediaStore.Video.Media.BUCKET_ID,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME
            )
            resolver.query(videoUri, videoProjection, selection, selectionArgs, sortOrder)?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val displayNameIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val modifiedIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_MODIFIED)
                val bucketIdIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_ID)
                val bucketNameIndex = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)

                while (cursor.moveToNext()) {
                    val videoId = cursor.getLong(idIndex)
                    val displayName = cursor.getString(displayNameIndex) ?: continue
                    val modifiedTs = cursor.getLong(modifiedIndex)
                    val bucketId = cursor.getString(bucketIdIndex) ?: continue
                    val bucketName = cursor.getString(bucketNameIndex)?.ifBlank { "Camera" } ?: "Camera"
                    val checkpointKey = buildCheckpointKey(bucketId, "video")
                    // 兼容历史数据：若没有媒体维度 checkpoint，回退到 bucket 级别旧值。
                    val checkpoint = checkpoints[checkpointKey] ?: checkpoints[bucketId] ?: 0L
                    if (modifiedTs <= checkpoint) continue

                    val contentUri = ContentUris.withAppendedId(videoUri, videoId)
                    out.add(
                        BackupCandidatePhoto(
                            uri = contentUri.toString(),
                            bucketId = bucketId,
                            bucketName = bucketName,
                            displayName = displayName,
                            modifiedTs = modifiedTs,
                            mediaType = "video",
                            checkpointKey = checkpointKey
                        )
                    )
                }
            }
        }

        out.sortedWith(
            compareBy<BackupCandidatePhoto> { it.modifiedTs }
                .thenBy { it.mediaType }
                .thenBy { it.uri }
        )
    }

    private suspend fun copyToTempFile(item: BackupCandidatePhoto): File? = withContext(Dispatchers.IO) {
        val resolver = applicationContext.contentResolver
        val defaultName = if (item.mediaType == "video") {
            "video_${item.modifiedTs}.mp4"
        } else {
            "photo_${item.modifiedTs}.jpg"
        }
        val safeName = item.displayName.ifBlank { defaultName }
            .replace('/', '_')
            .replace('\\', '_')
        val tempDir = File(applicationContext.cacheDir, "backup_upload_tmp")
        if (!tempDir.exists()) tempDir.mkdirs()
        val tempFile = File(tempDir, "${System.nanoTime()}_$safeName")

        return@withContext try {
            resolver.openInputStream(android.net.Uri.parse(item.uri))?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output, bufferSize = 256 * 1024)
                }
            } ?: return@withContext null
            tempFile
        } catch (_: Exception) {
            tempFile.delete()
            null
        }
    }

    private suspend fun saveResult(message: String) {
        backupDataStore.saveBackupResult(System.currentTimeMillis() / 1000, message)
    }

    private fun buildRelativePath(bucketName: String, displayName: String): String {
        val safeBucket = bucketName.replace('/', '_').replace('\\', '_')
        val safeName = displayName.replace('/', '_').replace('\\', '_')
        return "$safeBucket/$safeName"
    }

    private fun buildCheckpointKey(bucketId: String, mediaType: String): String {
        return "${bucketId}__${mediaType.lowercase()}"
    }

    private fun hasMediaReadPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasImageReadPermission(context) || hasVideoReadPermission(context)
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasImageReadPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasVideoReadPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VIDEO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }
}

private data class BackupCandidatePhoto(
    val uri: String,
    val bucketId: String,
    val bucketName: String,
    val displayName: String,
    val modifiedTs: Long,
    val mediaType: String,
    // 增量 checkpoint key（按 bucket + 媒体类型 细分）
    val checkpointKey: String
)
