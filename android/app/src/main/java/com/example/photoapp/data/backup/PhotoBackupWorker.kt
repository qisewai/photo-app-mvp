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
 * 后台照片备份 Worker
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

        if (!hasPhotoReadPermission(applicationContext)) {
            saveResult("缺少照片读取权限，无法备份")
            return androidx.work.ListenableWorker.Result.success()
        }

        val checkpoints = backupDataStore.bucketCheckpoints.first().toMutableMap()
        val candidates = queryCandidatePhotos(selectedBuckets, checkpoints)
        if (candidates.isEmpty()) {
            saveResult("没有需要上传的新照片")
            return androidx.work.ListenableWorker.Result.success()
        }

        var uploadedCount = 0
        var failedCount = 0
        val maxUploadPerRun = 300
        val uploadBatch = candidates.take(maxUploadPerRun)

        for (item in uploadBatch) {
            val tempFile = copyToTempFile(item)
            if (tempFile == null) {
                failedCount += 1
                continue
            }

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
                    val oldCheckpoint = checkpoints[item.bucketId] ?: 0L
                    if (item.modifiedTs > oldCheckpoint) {
                        checkpoints[item.bucketId] = item.modifiedTs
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
                        return androidx.work.ListenableWorker.Result.failure()
                    }
                }
            }
        }

        backupDataStore.saveBucketCheckpoints(checkpoints)
        val moreText = if (candidates.size > maxUploadPerRun) {
            "，剩余 ${candidates.size - maxUploadPerRun} 张待下次继续"
        } else {
            ""
        }
        saveResult("备份完成：成功 $uploadedCount，失败 $failedCount$moreText")
        return androidx.work.ListenableWorker.Result.success()
    }

    private suspend fun queryCandidatePhotos(
        selectedBucketIds: Set<String>,
        checkpoints: Map<String, Long>
    ): List<BackupCandidatePhoto> = withContext(Dispatchers.IO) {
        val resolver = applicationContext.contentResolver
        val uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME
        )

        val placeholders = selectedBucketIds.joinToString(",") { "?" }
        val selection = "${MediaStore.Images.Media.BUCKET_ID} IN ($placeholders)"
        val selectionArgs = selectedBucketIds.toTypedArray()
        val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} ASC"

        val out = mutableListOf<BackupCandidatePhoto>()
        resolver.query(uri, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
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
                val checkpoint = checkpoints[bucketId] ?: 0L
                if (modifiedTs <= checkpoint) continue

                val contentUri = ContentUris.withAppendedId(uri, imageId)
                out.add(
                    BackupCandidatePhoto(
                        uri = contentUri.toString(),
                        bucketId = bucketId,
                        bucketName = bucketName,
                        displayName = displayName,
                        modifiedTs = modifiedTs
                    )
                )
            }
        }
        out
    }

    private suspend fun copyToTempFile(item: BackupCandidatePhoto): File? = withContext(Dispatchers.IO) {
        val resolver = applicationContext.contentResolver
        val safeName = item.displayName.ifBlank { "photo_${item.modifiedTs}.jpg" }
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

    private fun hasPhotoReadPermission(context: Context): Boolean {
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
}

private data class BackupCandidatePhoto(
    val uri: String,
    val bucketId: String,
    val bucketName: String,
    val displayName: String,
    val modifiedTs: Long
)
